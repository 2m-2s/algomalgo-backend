package com._2m2s.algomalgo.domain.auth.service;

import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.ErrorCode;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/** FUNC-AUTH-002, FUNC-AUTH-006 GitHub 일반 로그인 콜백을 처리하고 결과 화면으로 이동시킴. */
@Service
public class GitHubOAuthHttpService {

	private final GitHubOAuthCallbackService callbacks;
	private final GitHubOAuthLoginService logins;
	private final LoginSessionService sessions;
	private final URI landing;
	private final URI home;

	GitHubOAuthHttpService(GitHubOAuthCallbackService callbacks, GitHubOAuthLoginService logins,
			LoginSessionService sessions, @Value("${app.frontend-url}") String frontendUrl) {
		this.callbacks = callbacks;
		this.logins = logins;
		this.sessions = sessions;
		this.landing = URI.create(frontendUrl);
		this.home = UriComponentsBuilder.fromUri(landing).pathSegment("home").build(true).toUri();
	}

	// FUNC-AUTH-002: 계정 처리와 Redis 세션 발급이 끝나면 홈으로 이동함.
	public void handleLoginCallback(HttpServletRequest request, HttpServletResponse response) throws IOException {
		HttpSession issuedSession = null;
		try {
			var exchange = callbacks.exchange(request, response);
			var account = logins.resolveAccount(request, exchange);
			callbacks.claimSessionIssuance(request, exchange);

			issuedSession = request.getSession(false);
			if (issuedSession == null) {
				throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
			}
			sessions.issue(account, issuedSession, request, response);
			redirect(response, home);
		} catch (BusinessException e) {
			redirect(response, failureLocation(e.getErrorCode()));
		} catch (DataAccessException e) {
			sessions.discard(issuedSession);
			if (response.isCommitted()) {
				throw e;
			}
			redirect(response, failureLocation(GlobalErrorCode.SERVICE_UNAVAILABLE));
		} catch (IOException e) {
			sessions.discard(issuedSession);
			throw e;
		}
	}

	// FUNC-AUTH-002: 서버에서 정한 랜딩 주소에 서비스 오류 코드만 추가함.
	private URI failureLocation(ErrorCode error) {
		return UriComponentsBuilder.fromUri(landing).replaceQueryParam("errorCode", error.getCode())
				.build(true).toUri();
	}

	// FUNC-AUTH-002: Spring Session이 세션을 저장하는 응답 커밋과 함께 본문 없는 302를 보냄.
	private static void redirect(HttpServletResponse response, URI location) throws IOException {
		response.setStatus(HttpServletResponse.SC_FOUND);
		response.setHeader(HttpHeaders.LOCATION, location.toASCIIString());
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		response.setHeader("Referrer-Policy", "no-referrer");
		response.setContentLength(0);
		response.flushBuffer();
	}
}
