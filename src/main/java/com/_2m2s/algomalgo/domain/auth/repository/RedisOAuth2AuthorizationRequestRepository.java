package com._2m2s.algomalgo.domain.auth.repository;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.Optional;
import org.springframework.security.jackson.SecurityJacksonModules;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** FUNC-AUTH-001, FUNC-AUTH-002 Spring Security의 OAuth 요청을 Redis 저장소에 연결함. */
@Component
public class RedisOAuth2AuthorizationRequestRepository
		implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

	private static final JsonMapper MAPPER = JsonMapper.builder()
			.addModules(SecurityJacksonModules.getModules(
					RedisOAuth2AuthorizationRequestRepository.class.getClassLoader()))
			.build();

	private final OAuthAttemptRepository attempts;

	public RedisOAuth2AuthorizationRequestRepository(OAuthAttemptRepository attempts) {
		this.attempts = attempts;
	}

	// FUNC-AUTH-001: OAuth 시작 요청을 현재 브라우저 세션에 결합해 저장함.
	@Override
	public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
			HttpServletRequest request, HttpServletResponse response) {
		if (authorizationRequest == null) {
			removeAuthorizationRequest(request, response);
			return;
		}

		String payload;
		try {
			payload = MAPPER.writeValueAsString(authorizationRequest);
		} catch (JacksonException e) {
			throw new IllegalStateException("OAuth 인증 요청을 저장할 수 없습니다.");
		}
		attempts.saveLatest(request.getSession().getId(), authorizationRequest.getState(), payload);
	}

	// FUNC-AUTH-002: 해당 세션과 state에 저장된 요청을 변경 없이 읽음.
	@Override
	public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
		return resolveAuthorizationRequest(request, false);
	}

	// FUNC-AUTH-002: 콜백의 state와 일치하는 요청을 한 번만 가져옴.
	@Override
	public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
			HttpServletResponse response) {
		return resolveAuthorizationRequest(request, true);
	}

	// FUNC-AUTH-002: 기존 세션과 단일 state를 확인한 뒤 저장된 요청을 복원함.
	private OAuth2AuthorizationRequest resolveAuthorizationRequest(HttpServletRequest request, boolean consume) {
		HttpSession session = request.getSession(false);
		String[] state = request.getParameterValues(OAuth2ParameterNames.STATE);
		if (session == null || state == null || state.length != 1) {
			return null;
		}
		Optional<String> payload = consume
				? attempts.consume(session.getId(), state[0])
				: attempts.load(session.getId(), state[0]);
		try {
			return payload.map(value -> MAPPER.readValue(value, OAuth2AuthorizationRequest.class)).orElse(null);
		} catch (JacksonException e) {
			throw new IllegalStateException("저장된 OAuth 인증 요청을 읽을 수 없습니다.");
		}
	}
}
