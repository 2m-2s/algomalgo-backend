package com._2m2s.algomalgo.domain.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.dto.LoginSessionPrincipal;
import com._2m2s.algomalgo.domain.auth.entity.User;
import com._2m2s.algomalgo.domain.auth.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "app.frontend-url=https://frontend.example.test")
@AutoConfigureMockMvc
class GitHubOAuthHttpServiceTest {

	private static final String CALLBACK = "/login/oauth2/code/github";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private GitHubOAuthAuthorizationService authorization;

	@Autowired
	private SessionRepository<? extends Session> redisSessions;

	@Autowired
	private UserRepository users;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoBean(name = "authorizationCodeTokenClient")
	private OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient;

	@MockitoBean
	private GitHubOAuthLoginService logins;

	private final Set<String> sessionIds = new LinkedHashSet<>();
	private Long userId;

	@AfterEach
	void cleanup() {
		sessionIds.forEach(redisSessions::deleteById);
		if (userId != null) {
			users.deleteById(userId);
		}
	}

	// FUNC-AUTH-002, FUNC-AUTH-006: 콜백 후 세션 ID를 교체하고 새 인증을 Redis에서 사용할 수 있는지 확인함.
	@Test
	void callbackRotatesSessionAndPersistsAuthentication() throws Exception {
		String originalId = createSession(redisSessions);
		String state = start(originalId);
		long githubId = ThreadLocalRandom.current().nextLong(1L << 53, Long.MAX_VALUE);
		var user = users.save(new User(githubId, "session-fixture", "https://example.test/avatar.png", null));
		userId = user.getId();
		when(tokenClient.getTokenResponse(any())).thenReturn(OAuth2AccessTokenResponse.withToken("fixture-token")
				.tokenType(OAuth2AccessToken.TokenType.BEARER).build());
		when(logins.resolveAccount(any(), any())).thenReturn(new LoginAccount(userId, user.getSessionVersion()));

		var response = mvc.perform(get(CALLBACK).secure(true).cookie(cookie(originalId))
						.param("state", state).param("code", "fixture-code").header("User-Agent", "fixture-browser"))
				.andExpect(status().isFound())
				.andExpect(redirectedUrl("https://frontend.example.test/home"))
				.andExpect(content().string(""))
				.andReturn().getResponse();

		Cookie issuedCookie = response.getCookie("SESSION");
		assertNotNull(issuedCookie);
		String newId = new String(Base64.getDecoder().decode(issuedCookie.getValue()), StandardCharsets.UTF_8);
		sessionIds.add(newId);
		assertNotEquals(originalId, newId);
		assertNull(redisSessions.findById(originalId));
		assertTrue(issuedCookie.isHttpOnly());
		assertTrue(issuedCookie.getSecure());

		Session stored = redisSessions.findById(newId);
		assertNotNull(stored);
		assertEquals(Duration.ofHours(5), stored.getMaxInactiveInterval());
		SecurityContext context = stored.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
		var principal = (LoginSessionPrincipal) context.getAuthentication().getPrincipal();
		assertEquals(userId.longValue(), principal.userId());
		assertEquals(user.getSessionVersion(), principal.sessionVersion());
		assertEquals("fixture-browser", principal.userAgent());
		assertNotNull(principal.managementId());

		mvc.perform(get("/api/session-check").secure(true).cookie(issuedCookie)).andExpect(status().isNotFound());

		jdbc.update("UPDATE users SET session_version = session_version + 1 WHERE id = ?", userId);
		mvc.perform(get("/api/session-check").secure(true).cookie(issuedCookie)).andExpect(status().isForbidden());
	}

	// FUNC-AUTH-002: 유효하지 않은 state로는 인가 코드를 교환하지 않고 실패 화면으로 이동함.
	@Test
	void invalidStateRedirectsToLanding() throws Exception {
		String originalId = createSession(redisSessions);
		start(originalId);

		mvc.perform(get(CALLBACK).cookie(cookie(originalId))
						.param("state", "invalid-fixture-state").param("code", "fixture-code"))
				.andExpect(status().isFound())
				.andExpect(redirectedUrl("https://frontend.example.test?errorCode=INVALID_OAUTH_STATE"));

		verifyNoInteractions(tokenClient, logins);
	}

	private <S extends Session> String createSession(SessionRepository<S> repository) {
		S session = repository.createSession();
		repository.save(session);
		sessionIds.add(session.getId());
		return session.getId();
	}

	private String start(String sessionId) {
		var request = new MockHttpServletRequest("GET", "/oauth2/authorization/github");
		request.setSession(new MockHttpSession(null, sessionId));
		var uri = authorization.prepareRedirect(request, new MockHttpServletResponse(), null).orElseThrow();
		String encodedState = UriComponentsBuilder.fromUri(uri).build(true).getQueryParams().getFirst("state");
		return UriUtils.decode(encodedState, StandardCharsets.UTF_8);
	}

	private static Cookie cookie(String sessionId) {
		return new Cookie("SESSION", Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8)));
	}
}
