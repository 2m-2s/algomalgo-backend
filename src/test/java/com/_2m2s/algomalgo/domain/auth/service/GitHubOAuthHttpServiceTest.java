package com._2m2s.algomalgo.domain.auth.service;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.dto.LoginSessionPrincipal;
import com._2m2s.algomalgo.domain.auth.entity.User;
import com._2m2s.algomalgo.domain.auth.repository.UserRepository;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {"app.frontend-url=https://frontend.example.test",
				"app.cors.allowed-origins=https://frontend.example.test"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(GitHubOAuthHttpServiceTest.ProtectedApiProbe.class)
class GitHubOAuthHttpServiceTest {

	private static final String START = "/oauth2/authorization/github";
	private static final String CALLBACK = "/login/oauth2/code/github";
	private static final String CSRF_PROBE = "/api/test/csrf-write";
	private static final String SESSION_READ_PROBE = "/api/test/session-read";
	private static final String LAST_AUTHENTICATED_AT = LoginSessionService.class.getName() + ".lastAuthenticatedAt";
	private static final String FRONTEND = "https://frontend.example.test";
	private static final String CSRF_COOKIE = "XSRF-TOKEN";
	private static final String CSRF_HEADER = "X-XSRF-TOKEN";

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
		Cookie preLoginCsrf = started.getCookie(CSRF_COOKIE);
		assertNotNull(preLoginCsrf);
		assertFalse(preLoginCsrf.isHttpOnly());
		assertTrue(preLoginCsrf.getSecure());
		assertEquals("Lax", preLoginCsrf.getAttribute("SameSite"));
		long githubId = ThreadLocalRandom.current().nextLong(1L << 53, Long.MAX_VALUE);
		var user = users.save(new User(githubId, "session-fixture", "https://example.test/avatar.png", null));
		userId = user.getId();
		when(tokenClient.getTokenResponse(any())).thenReturn(OAuth2AccessTokenResponse.withToken("fixture-token")
				.tokenType(OAuth2AccessToken.TokenType.BEARER).build());
		when(logins.resolveAccount(any(), any())).thenReturn(new LoginAccount(userId, user.getSessionVersion()));

		var response = mvc.perform(get(CALLBACK).secure(true).cookie(browserCookie, preLoginCsrf)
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
		Cookie issuedCsrf = response.getCookie(CSRF_COOKIE);
		assertNotNull(issuedCsrf);
		assertFalse(preLoginCsrf.getValue().equals(issuedCsrf.getValue()));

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
		mvc.perform(get("/api/session-check").secure(true).cookie(browserCookie))
				.andExpect(status().isUnauthorized())
				.andExpect(apiError(GlobalErrorCode.UNAUTHORIZED));

		mvc.perform(post(CSRF_PROBE).secure(true).cookie(issuedCookie, issuedCsrf))
				.andExpect(status().isForbidden())
				.andExpect(apiError(GlobalErrorCode.INVALID_CSRF_TOKEN));
		mvc.perform(post(CSRF_PROBE).secure(true).cookie(issuedCookie, issuedCsrf)
						.header(CSRF_HEADER, preLoginCsrf.getValue()))
				.andExpect(status().isForbidden())
				.andExpect(apiError(GlobalErrorCode.INVALID_CSRF_TOKEN));
		mvc.perform(post(CSRF_PROBE).secure(true).cookie(issuedCookie, issuedCsrf)
						.header(HttpHeaders.ORIGIN, FRONTEND).header(CSRF_HEADER, issuedCsrf.getValue()))
				.andExpect(status().isNoContent())
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));

		jdbc.update("UPDATE users SET session_version = session_version + 1 WHERE id = ?", userId);
		mvc.perform(get("/api/session-check").secure(true).cookie(issuedCookie))
				.andExpect(status().isUnauthorized())
				.andExpect(apiError(GlobalErrorCode.UNAUTHORIZED));
		var revoked = mvc.perform(get(START).secure(true).cookie(issuedCookie))
				.andExpect(status().isFound())
				.andReturn().getResponse();
		readState(revoked.getHeader("Location"));
	}

	// FUNC-AUTH-005, FUNC-AUTH-006: 마지막 인증부터 5시간이 되는 경계에서 보호 요청을 검증함.
	@Test
	void protectedRequestExpiresAtFiveHoursSinceLastAuthentication() throws Exception {
		long githubId = ThreadLocalRandom.current().nextLong(1L << 53, Long.MAX_VALUE);
		var user = users.save(new User(githubId, "session-idle-fixture", "https://example.test/avatar.png", null));
		userId = user.getId();

		Instant now = Instant.now();
		Instant fiveHoursAgo = now.minus(Duration.ofHours(5));
		Cookie before = saveLoginSession(redisSessions, user, fiveHoursAgo.plusNanos(1));
		Cookie at = saveLoginSession(redisSessions, user, fiveHoursAgo);
		Cookie after = saveLoginSession(redisSessions, user, fiveHoursAgo.minusNanos(1));

		try (var time = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
			time.when(Instant::now).thenReturn(now);
			mvc.perform(get(SESSION_READ_PROBE).secure(true).cookie(before))
					.andExpect(status().isOk());
			mvc.perform(get(SESSION_READ_PROBE).secure(true).cookie(at))
					.andExpect(status().isUnauthorized())
					.andExpect(apiError(GlobalErrorCode.UNAUTHORIZED));
			mvc.perform(get(SESSION_READ_PROBE).secure(true).cookie(after))
					.andExpect(status().isUnauthorized())
					.andExpect(apiError(GlobalErrorCode.UNAUTHORIZED));
		}

		assertEquals(now, readLastAuthenticatedAt(before));
		assertEquals(fiveHoursAgo, readLastAuthenticatedAt(at));
		assertEquals(fiveHoursAgo.minusNanos(1), readLastAuthenticatedAt(after));
	}

	// FUNC-AUTH-005: 비로그인 응답은 브라우저의 Accept 헤더와 관계없이 공통 JSON을 반환함.
	@Test
	void anonymousProtectedRequestReturnsJsonWithoutCreatingSession() throws Exception {
		var response = mvc.perform(get("/api/session-check").secure(true).accept(MediaType.TEXT_HTML))
				.andExpect(status().isUnauthorized())
				.andExpect(apiError(GlobalErrorCode.UNAUTHORIZED))
				.andReturn().getResponse();
		assertNull(response.getCookie("SESSION"));
	}

	// FUNC-AUTH-005: 비로그인 상태 변경 요청의 CSRF 실패와 인증 실패를 구분함.
	@Test
	void missingCsrfIsRejectedBeforeAuthentication() throws Exception {
		var response = mvc.perform(post(CSRF_PROBE).secure(true).accept(MediaType.TEXT_HTML))
				.andExpect(status().isForbidden())
				.andExpect(apiError(GlobalErrorCode.INVALID_CSRF_TOKEN))
				.andReturn().getResponse();
		Cookie csrf = response.getCookie(CSRF_COOKIE);
		assertNotNull(csrf);

		mvc.perform(post(CSRF_PROBE).secure(true).cookie(csrf).header(CSRF_HEADER, csrf.getValue()))
				.andExpect(status().isUnauthorized())
				.andExpect(apiError(GlobalErrorCode.UNAUTHORIZED));
	}

	// FUNC-AUTH-002: 허용된 프런트 출처의 CSRF 헤더 사전 요청이 통과하는지 확인함.
	@Test
	void corsPreflightAllowsCsrfHeaderWithCredentials() throws Exception {
		mvc.perform(options(CSRF_PROBE).secure(true)
						.header(HttpHeaders.ORIGIN, FRONTEND)
						.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
						.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, CSRF_HEADER))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString(CSRF_HEADER)));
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

	@RestController
	static class ProtectedApiProbe {

		@GetMapping(SESSION_READ_PROBE)
		void read() {
		}

		@PostMapping(CSRF_PROBE)
		@ResponseStatus(HttpStatus.NO_CONTENT)
		void accept() {
		}
	}

	private static ResultMatcher apiError(GlobalErrorCode code) {
		return result -> {
			content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON).match(result);
			content().json("""
					{"success":false,"code":"%s","message":"%s","data":null}
					""".formatted(code.getCode(), code.getMessage()), JsonCompareMode.STRICT).match(result);
		};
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

	// FUNC-AUTH-006: Redis 세션 TTL은 새로 시작하고 마지막 인증 시각만 경계 조건에 맞춰 저장함.
	private <S extends Session> Cookie saveLoginSession(SessionRepository<S> sessions, User user,
			Instant lastAuthenticatedAt) {
		S session = sessions.createSession();
		session.setMaxInactiveInterval(Duration.ofHours(5));
		session.setAttribute(LAST_AUTHENTICATED_AT, lastAuthenticatedAt);
		var principal = new LoginSessionPrincipal(user.getId(), user.getSessionVersion(), UUID.randomUUID(),
				lastAuthenticatedAt.minusSeconds(60), null);
		var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
		session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
				new SecurityContextImpl(authentication));
		sessions.save(session);
		sessionIds.add(session.getId());
		String encodedId = Base64.getEncoder().encodeToString(session.getId().getBytes(StandardCharsets.UTF_8));
		return new Cookie("SESSION", encodedId);
	}

	// FUNC-AUTH-006: 보호 요청을 처리한 후 Redis에 기록된 마지막 인증 시각을 읽음.
	private Instant readLastAuthenticatedAt(Cookie cookie) {
		Session session = redisSessions.findById(readSessionId(cookie));
		assertNotNull(session);
		return session.getAttribute(LAST_AUTHENTICATED_AT);
	}

	private static String readSessionId(Cookie cookie) {
		return new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.UTF_8);
	}
}
