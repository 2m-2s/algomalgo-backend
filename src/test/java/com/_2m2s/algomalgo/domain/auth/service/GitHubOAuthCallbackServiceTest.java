package com._2m2s.algomalgo.domain.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com._2m2s.algomalgo.domain.auth.dto.GitHubOAuthPurpose;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.domain.auth.repository.OAuthAttemptRepository;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

@ExtendWith(MockitoExtension.class)
class GitHubOAuthCallbackServiceTest {

	private static final String STATE = "fixture-state";
	private static final String VERIFIER = "fixture-verifier";
	private static final String CODE = "fixture-code";
	private static final String REDIRECT = "https://example.test/login/oauth2/code/github";

	@Mock
	private AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequests;

	@Mock
	private OAuthAttemptRepository attempts;

	@Mock
	private SessionRepository<Session> sessions;

	@Mock
	private ClientRegistrationRepository registrations;

	@Mock
	private OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient;

	@Captor
	private ArgumentCaptor<OAuth2AuthorizationCodeGrantRequest> grant;

	private GitHubOAuthCallbackService service;
	private MockHttpServletRequest request;
	private MockHttpServletResponse response;
	private OAuth2AuthorizationRequest authorization;

	@BeforeEach
	void setUp() {
		service = new GitHubOAuthCallbackService(authorizationRequests, attempts, sessions, registrations, tokenClient);
		request = new MockHttpServletRequest("GET", "/login/oauth2/code/github");
		request.getSession();
		request.setParameter(OAuth2ParameterNames.STATE, STATE);
		request.setParameter(OAuth2ParameterNames.CODE, CODE);
		response = new MockHttpServletResponse();
		authorization = OAuth2AuthorizationRequest.authorizationCode()
				.authorizationUri("https://github.com/login/oauth/authorize")
				.clientId("fixture-client")
				.redirectUri(REDIRECT)
				.state(STATE)
				.attributes(Map.of(OAuth2ParameterNames.REGISTRATION_ID, "github",
						PkceParameterNames.CODE_VERIFIER, VERIFIER, "purpose", "LOGIN"))
				.build();
	}

	// FUNC-AUTH-002: 소모한 요청의 PKCE 검증값과 콜백 주소로 교환한 뒤 최신 여부를 확인함.
	@Test
	void exchangesConsumedRequestAndChecksLatestState() {
		var tokens = tokenResponse();
		stubTokenExchange();
		when(tokenClient.getTokenResponse(any())).thenReturn(tokens);
		when(sessions.findById(request.getSession(false).getId())).thenReturn(mock(Session.class));
		when(attempts.isLatest(request.getSession(false).getId(), STATE)).thenReturn(true);

		var result = service.exchange(request, response);

		var order = inOrder(authorizationRequests, tokenClient, sessions, attempts);
		order.verify(authorizationRequests).removeAuthorizationRequest(request, response);
		order.verify(tokenClient).getTokenResponse(grant.capture());
		order.verify(sessions).findById(request.getSession(false).getId());
		order.verify(attempts).isLatest(request.getSession(false).getId(), STATE);

		var exchange = grant.getValue().getAuthorizationExchange();
		assertEquals(REDIRECT, exchange.getAuthorizationResponse().getRedirectUri());
		assertEquals(CODE, exchange.getAuthorizationResponse().getCode());
		assertEquals(VERIFIER,
				exchange.getAuthorizationRequest().getAttributes().get(PkceParameterNames.CODE_VERIFIER));
		assertEquals(GitHubOAuthPurpose.LOGIN, result.purpose());
		assertSame(tokens, result.tokens());
		assertFalse(result.toString().contains("fixture"));
	}

	// FUNC-AUTH-002: 교환 도중 새 인증 시도가 시작되면 결과를 폐기함.
	@Test
	void rejectsRequestReplacedDuringTokenExchange() {
		stubTokenExchange();
		when(sessions.findById(request.getSession(false).getId())).thenReturn(mock(Session.class));
		when(tokenClient.getTokenResponse(any())).thenReturn(tokenResponse());

		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(AuthErrorCode.INVALID_OAUTH_STATE, failure.getErrorCode());
	}

	// FUNC-AUTH-002: 요청에 세션이 있어도 Redis에서 만료됐으면 교환 결과를 거절함.
	@Test
	void rejectsSessionMissingFromRedis() {
		stubTokenExchange();
		when(tokenClient.getTokenResponse(any())).thenReturn(tokenResponse());

		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(AuthErrorCode.INVALID_OAUTH_STATE, failure.getErrorCode());
		verifyNoInteractions(attempts);
	}

	// FUNC-AUTH-002: 이미 소모됐거나 불일치하는 state는 GitHub에 전달하지 않음.
	@Test
	void rejectsMissingSavedRequestBeforeCallingGitHub() {
		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(AuthErrorCode.INVALID_OAUTH_STATE, failure.getErrorCode());
		verifyNoInteractions(tokenClient);
	}

	// FUNC-AUTH-002: code와 error가 동시에 있으면 저장된 시도를 소모하지 않음.
	@Test
	void rejectsCallbackWithCodeAndError() {
		request.setParameter(OAuth2ParameterNames.ERROR, "access_denied");

		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(GlobalErrorCode.INVALID_INPUT, failure.getErrorCode());
		verifyNoInteractions(authorizationRequests, tokenClient);
	}

	// FUNC-AUTH-002: 인증 취소는 문서에 정의된 오류 코드로 변환함.
	@Test
	void convertsGitHubCancellation() {
		request.removeParameter(OAuth2ParameterNames.CODE);
		request.setParameter(OAuth2ParameterNames.ERROR, "access_denied");
		when(authorizationRequests.removeAuthorizationRequest(request, response)).thenReturn(authorization);

		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(AuthErrorCode.GITHUB_AUTH_DENIED, failure.getErrorCode());
		verifyNoInteractions(tokenClient);
	}

	// FUNC-AUTH-002: Redis 장애와 유효하지 않은 state를 구분함.
	@Test
	void convertsRedisFailure() {
		when(authorizationRequests.removeAuthorizationRequest(request, response))
				.thenThrow(new DataAccessResourceFailureException("fixture-error"));

		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(GlobalErrorCode.SERVICE_UNAVAILABLE, failure.getErrorCode());
		verifyNoInteractions(tokenClient);
	}

	// FUNC-AUTH-002: GitHub의 원본 오류를 노출하지 않고 교환 실패 코드로 변환함.
	@Test
	void convertsTokenExchangeFailure() {
		stubTokenExchange();
		when(tokenClient.getTokenResponse(any()))
				.thenThrow(new OAuth2AuthorizationException(new OAuth2Error("invalid_grant", "fixture-error", null)));

		var failure = assertThrows(BusinessException.class, () -> service.exchange(request, response));

		assertEquals(AuthErrorCode.GITHUB_AUTH_FAILED, failure.getErrorCode());
		assertEquals("GITHUB_AUTH_FAILED", failure.getMessage());
	}

	private void stubTokenExchange() {
		var github = CommonOAuth2Provider.GITHUB.getBuilder("github")
				.clientId("fixture-client")
				.clientSecret("fixture-secret")
				.build();
		when(authorizationRequests.removeAuthorizationRequest(request, response)).thenReturn(authorization);
		when(registrations.findByRegistrationId("github")).thenReturn(github);
	}

	private OAuth2AccessTokenResponse tokenResponse() {
		return OAuth2AccessTokenResponse.withToken("fixture-token")
				.tokenType(OAuth2AccessToken.TokenType.BEARER)
				.build();
	}
}
