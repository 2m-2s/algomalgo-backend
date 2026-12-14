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
import java.net.URI;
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

	private static final String START = "/oauth2/authorization/github";
	private static final String CALLBACK = "/login/oauth2/code/github";

	@Autowired
	private MockMvc mvc;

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

	// FUNC-AUTH-001, FUNC-AUTH-002, FUNC-AUTH-006: 시작부터 콜백과 Redis 로그인 세션 발급까지 확인함.
	@Test
	void callbackRotatesSessionAndPersistsAuthentication() throws Exception {
		var started = mvc.perform(get(START).secure(true))
				.andExpect(status().isFound())
				.andExpect(content().string(""))
				.andReturn().getResponse();
		Cookie browserCookie = started.getCookie("SESSION");
		assertNotNull(browserCookie);
		String originalId = readSessionId(browserCookie);
		sessionIds.add(originalId);
		assertTrue(browserCookie.isHttpOnly());
		assertTrue(browserCookie.getSecure());
		assertNotNull(redisSessions.findById(originalId));
		String state = readState(started.getHeader("Location"));
		long githubId = ThreadLocalRandom.current().nextLong(1L << 53, Long.MAX_VALUE);
		var user = users.save(new User(githubId, "session-fixture", "https://example.test/avatar.png", null));
		userId = user.getId();
		when(tokenClient.getTokenResponse(any())).thenReturn(OAuth2AccessTokenResponse.withToken("fixture-token")
				.tokenType(OAuth2AccessToken.TokenType.BEARER).build());
		when(logins.resolveAccount(any(), any())).thenReturn(new LoginAccount(userId, user.getSessionVersion()));

		var response = mvc.perform(get(CALLBACK).secure(true).cookie(browserCookie)
						.param("state", state).param("code", "fixture-code").header("User-Agent", "fixture-browser"))
				.andExpect(status().isFound())
				.andExpect(redirectedUrl("https://frontend.example.test/home"))
				.andExpect(content().string(""))
				.andReturn().getResponse();

		Cookie issuedCookie = response.getCookie("SESSION");
		assertNotNull(issuedCookie);
		String newId = readSessionId(issuedCookie);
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

		var alreadyLoggedIn = mvc.perform(get(START).secure(true).cookie(issuedCookie).param("purpose", "LOGIN"))
				.andExpect(status().isFound())
				.andExpect(redirectedUrl("https://frontend.example.test/home"))
				.andReturn().getResponse();
		assertNull(alreadyLoggedIn.getCookie("SESSION"));
		assertNotNull(redisSessions.findById(newId));

		mvc.perform(get("/api/session-check").secure(true).cookie(issuedCookie)).andExpect(status().isNotFound());

		jdbc.update("UPDATE users SET session_version = session_version + 1 WHERE id = ?", userId);
		mvc.perform(get("/api/session-check").secure(true).cookie(issuedCookie)).andExpect(status().isForbidden());
		var revoked = mvc.perform(get(START).secure(true).cookie(issuedCookie))
				.andExpect(status().isFound())
				.andReturn().getResponse();
		readState(revoked.getHeader("Location"));
	}

	// FUNC-AUTH-002: 유효하지 않은 state로는 인가 코드를 교환하지 않고 실패 화면으로 이동함.
	@Test
	void invalidStateRedirectsToLanding() throws Exception {
		var started = mvc.perform(get(START)).andExpect(status().isFound()).andReturn().getResponse();
		Cookie browserCookie = started.getCookie("SESSION");
		assertNotNull(browserCookie);
		sessionIds.add(readSessionId(browserCookie));

		mvc.perform(get(CALLBACK).cookie(browserCookie)
						.param("state", "invalid-fixture-state").param("code", "fixture-code"))
				.andExpect(status().isFound())
				.andExpect(redirectedUrl("https://frontend.example.test?errorCode=INVALID_OAUTH_STATE"));

		verifyNoInteractions(tokenClient, logins);
	}

	// FUNC-AUTH-001: 처리 범위 밖의 목적과 중복 파라미터는 인증 시도나 브라우저 세션을 만들지 않음.
	@Test
	void unsupportedOrDuplicatePurposeRedirectsToLanding() throws Exception {
		for (String[] purpose : new String[][] {{"REPOSITORY_CONNECT"}, {"WITHDRAWAL_CANCEL"}, {"UNKNOWN"},
				{"LOGIN", "LOGIN"}}) {
			var response = mvc.perform(get(START).param("purpose", purpose))
					.andExpect(status().isFound())
					.andExpect(redirectedUrl("https://frontend.example.test?errorCode=INVALID_INPUT"))
					.andExpect(content().string(""))
					.andReturn().getResponse();
			assertNull(response.getCookie("SESSION"));
		}
		verifyNoInteractions(tokenClient, logins);
	}

	private static String readState(String location) {
		URI redirect = URI.create(location);
		assertEquals("https", redirect.getScheme());
		assertEquals("github.com", redirect.getHost());
		assertEquals("/login/oauth/authorize", redirect.getPath());
		var query = UriComponentsBuilder.fromUri(redirect).build(true).getQueryParams();
		assertEquals("S256", query.getFirst("code_challenge_method"));
		String state = query.getFirst("state");
		assertNotNull(state);
		return UriUtils.decode(state, StandardCharsets.UTF_8);
	}

	private static String readSessionId(Cookie cookie) {
		return new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.UTF_8);
	}
}
