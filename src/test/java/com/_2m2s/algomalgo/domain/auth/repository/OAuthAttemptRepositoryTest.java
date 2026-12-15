package com._2m2s.algomalgo.domain.auth.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;

@SpringBootTest
class OAuthAttemptRepositoryTest {

	@Autowired
	private OAuthAttemptRepository repository;

	@Autowired
	private RedisOAuth2AuthorizationRequestRepository authorizationRequests;

	// FUNC-AUTH-001, FUNC-AUTH-002: 이전 시도와 다른 브라우저의 콜백 거절 및 재사용 방지를 확인함.
	@Test
	void latestAttemptCanOnlyBeConsumedOnceByItsBrowser() {
		String browserSessionId = UUID.randomUUID().toString();
		String otherBrowserSessionId = UUID.randomUUID().toString();

		repository.saveLatest(browserSessionId, "first-state", "first-request");
		repository.saveLatest(browserSessionId, "latest-state", "latest-request");

		assertEquals(Optional.empty(), repository.consume(browserSessionId, "first-state"));
		assertEquals(Optional.empty(), repository.consume(otherBrowserSessionId, "latest-state"));
		assertEquals(Optional.of("latest-request"), repository.consume(browserSessionId, "latest-state"));
		assertEquals(Optional.empty(), repository.consume(browserSessionId, "latest-state"));
		assertTrue(repository.isLatest(browserSessionId, "latest-state"));
		repository.saveLatest(browserSessionId, "replacement-state", "replacement-request");
		assertFalse(repository.isLatest(browserSessionId, "latest-state"));
	}

	// FUNC-AUTH-001, FUNC-AUTH-002: OAuth 요청 복원과 콜백의 일회성 처리를 확인함.
	@Test
	void savedAuthorizationRequestCanBeRestoredAndConsumedOnce() {
		var start = new MockHttpServletRequest();
		var callback = new MockHttpServletRequest();
		var response = new MockHttpServletResponse();
		var authorizationRequest = OAuth2AuthorizationRequest.authorizationCode()
				.authorizationUri("https://github.com/login/oauth/authorize")
				.clientId("fixture-client")
				.redirectUri("http://localhost/login/oauth2/code/github")
				.state("fixture-state")
				.attributes(Map.of(OAuth2ParameterNames.REGISTRATION_ID, "github",
						PkceParameterNames.CODE_VERIFIER, "fixture-verifier"))
				.build();
		authorizationRequests.saveAuthorizationRequest(authorizationRequest, start, response);
		callback.setSession(start.getSession(false));

		callback.setParameter(OAuth2ParameterNames.STATE, "fixture-state", "duplicate-state");
		assertNull(authorizationRequests.removeAuthorizationRequest(callback, response));

		callback.setParameter(OAuth2ParameterNames.STATE, "fixture-state");
		var loaded = authorizationRequests.loadAuthorizationRequest(callback);
		assertEquals(authorizationRequest.getRedirectUri(), loaded.getRedirectUri());
		assertEquals(authorizationRequest.getAttributes(), loaded.getAttributes());
		var consumed = authorizationRequests.removeAuthorizationRequest(callback, response);
		assertEquals(authorizationRequest.getAttributes(), consumed.getAttributes());
		assertNull(authorizationRequests.loadAuthorizationRequest(callback));
	}
}
