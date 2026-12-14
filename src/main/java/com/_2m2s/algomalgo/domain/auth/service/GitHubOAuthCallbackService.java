package com._2m2s.algomalgo.domain.auth.service;

import static com._2m2s.algomalgo.domain.auth.service.GitHubOAuthAuthorizationService.GITHUB_REGISTRATION_ID;
import static com._2m2s.algomalgo.domain.auth.service.GitHubOAuthAuthorizationService.PURPOSE_ATTRIBUTE;

import com._2m2s.algomalgo.domain.auth.dto.GitHubOAuthPurpose;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.domain.auth.repository.OAuthAttemptRepository;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.ErrorCode;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.dao.DataAccessException;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** FUNC-AUTH-002 브라우저에 결합된 GitHub OAuth 콜백을 검증하고 인가 코드를 교환함. */
@Service
class GitHubOAuthCallbackService {

	private final AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequests;
	private final OAuthAttemptRepository attempts;
	private final SessionRepository<? extends Session> sessions;
	private final ClientRegistrationRepository registrations;
	private final OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient;

	GitHubOAuthCallbackService(AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequests,
			OAuthAttemptRepository attempts, SessionRepository<? extends Session> sessions,
			ClientRegistrationRepository registrations,
			OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient) {
		this.authorizationRequests = authorizationRequests;
		this.attempts = attempts;
		this.sessions = sessions;
		this.registrations = registrations;
		this.tokenClient = tokenClient;
	}

	// FUNC-AUTH-002: 유효한 시도를 한 번만 소모하고 교환 뒤에도 최신 시도인지 확인함.
	VerifiedExchange exchange(HttpServletRequest request, HttpServletResponse response) {
		HttpSession session = request.getSession(false);
		String state = readParameter(request, OAuth2ParameterNames.STATE, AuthErrorCode.INVALID_OAUTH_STATE);
		if (session == null || state == null) {
			throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
		}
		String sessionId = session.getId();

		String code = readParameter(request, OAuth2ParameterNames.CODE, GlobalErrorCode.INVALID_INPUT);
		String error = readParameter(request, OAuth2ParameterNames.ERROR, GlobalErrorCode.INVALID_INPUT);
		if ((code == null) == (error == null)) {
			throw new BusinessException(GlobalErrorCode.INVALID_INPUT);
		}

		OAuth2AuthorizationRequest authorization;
		try {
			authorization = authorizationRequests.removeAuthorizationRequest(request, response);
		} catch (DataAccessException e) {
			throw new BusinessException(GlobalErrorCode.SERVICE_UNAVAILABLE);
		}

		GitHubOAuthPurpose purpose = resolveSavedPurpose(authorization);
		if (error != null) {
			throw new BusinessException(OAuth2ErrorCodes.ACCESS_DENIED.equals(error)
					? AuthErrorCode.GITHUB_AUTH_DENIED : AuthErrorCode.GITHUB_AUTH_FAILED);
		}

		ClientRegistration registration = registrations.findByRegistrationId(GITHUB_REGISTRATION_ID);
		if (registration == null) {
			throw new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR);
		}
		var result = new VerifiedExchange(purpose, sessionId, registration, authorization,
				exchangeCode(registration, authorization, code));
		requireLatest(request, result);
		return result;
	}

	// FUNC-AUTH-002: 브라우저 세션이 Redis에 남아 있고 해당 state가 최신인지 확인함.
	void requireLatest(HttpServletRequest request, VerifiedExchange exchange) {
		String sessionId = exchange.browserSessionId();
		HttpSession currentSession = request.getSession(false);
		if (currentSession == null || !sessionId.equals(currentSession.getId())) {
			throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
		}

		try {
			if (sessions.findById(sessionId) == null
					|| !attempts.isLatest(sessionId, exchange.authorization().getState())) {
				throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
			}
		} catch (DataAccessException e) {
			throw new BusinessException(GlobalErrorCode.SERVICE_UNAVAILABLE);
		}
	}

	// FUNC-AUTH-002, FUNC-AUTH-006: 계정 처리 뒤에도 유효한 시도만 한 번 세션 발급으로 넘김.
	void claimSessionIssuance(HttpServletRequest request, VerifiedExchange exchange) {
		requireLatest(request, exchange);
		try {
			if (!attempts.claimSessionIssuance(exchange.browserSessionId(), exchange.authorization().getState())) {
				throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
			}
		} catch (DataAccessException e) {
			throw new BusinessException(GlobalErrorCode.SERVICE_UNAVAILABLE);
		}
	}

	// FUNC-AUTH-002: 서버가 저장한 GitHub 요청과 인증 목적만 신뢰함.
	private static GitHubOAuthPurpose resolveSavedPurpose(OAuth2AuthorizationRequest authorization) {
		if (authorization == null
				|| !GITHUB_REGISTRATION_ID.equals(authorization.getAttribute(OAuth2ParameterNames.REGISTRATION_ID))
				|| !(authorization.getAttributes().get(PkceParameterNames.CODE_VERIFIER) instanceof String verifier)
				|| !StringUtils.hasText(verifier)
				|| !(authorization.getAttributes().get(PURPOSE_ATTRIBUTE) instanceof String purpose)) {
			throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
		}
		try {
			return GitHubOAuthPurpose.valueOf(purpose);
		} catch (IllegalArgumentException e) {
			throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
		}
	}

	// FUNC-AUTH-002: 저장한 콜백 주소와 PKCE 검증값을 사용해 인가 코드를 교환함.
	private OAuth2AccessTokenResponse exchangeCode(ClientRegistration registration,
			OAuth2AuthorizationRequest authorization, String code) {
		var response = OAuth2AuthorizationResponse.success(code)
				.redirectUri(authorization.getRedirectUri())
				.state(authorization.getState())
				.build();
		var exchange = new OAuth2AuthorizationExchange(authorization, response);

		try {
			return tokenClient.getTokenResponse(new OAuth2AuthorizationCodeGrantRequest(registration, exchange));
		} catch (OAuth2AuthorizationException e) {
			throw new BusinessException(AuthErrorCode.GITHUB_AUTH_FAILED);
		}
	}

	// FUNC-AUTH-002: 빈 값과 중복 파라미터를 거절하고 생략된 파라미터를 구분함.
	private static String readParameter(HttpServletRequest request, String name, ErrorCode invalid) {
		String[] values = request.getParameterValues(name);
		if (values == null) {
			return null;
		}
		if (values.length != 1 || !StringUtils.hasText(values[0])) {
			throw new BusinessException(invalid);
		}
		return values[0];
	}

	/** FUNC-AUTH-002 목적별 후속 처리가 사용할 교환 결과를 auth 서비스 패키지 안에서 전달함. */
	record VerifiedExchange(GitHubOAuthPurpose purpose, String browserSessionId, ClientRegistration registration,
			OAuth2AuthorizationRequest authorization, OAuth2AccessTokenResponse tokens) {

		// FUNC-AUTH-002: 문자열에는 인증 목적만 표시함.
		@Override
		public String toString() {
			return "VerifiedExchange[purpose=" + purpose + "]";
		}
	}
}
