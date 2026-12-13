package com._2m2s.algomalgo.domain.auth.exception;

import com._2m2s.algomalgo.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** FUNC-AUTH-001, FUNC-AUTH-003 GitHub OAuth 실패 리다이렉트에 사용하는 인증 오류 코드임. */
@Getter
@RequiredArgsConstructor
public enum AuthErrorCode implements ErrorCode {

	GITHUB_AUTH_DENIED(HttpStatus.FOUND, "GitHub 인증이 취소되거나 거절되었습니다. 다시 로그인해주세요."),
	INVALID_OAUTH_STATE(HttpStatus.FOUND, "로그인 요청이 만료되었거나 유효하지 않습니다. 다시 로그인해주세요."),
	GITHUB_AUTH_FAILED(HttpStatus.FOUND, "GitHub 인증을 완료하지 못했습니다. 다시 로그인해주세요."),
	GITHUB_PROFILE_INCOMPLETE(
			HttpStatus.FOUND,
			"GitHub 가입에 필요한 정보를 확인할 수 없습니다. GitHub 프로필의 필수 정보를 확인한 뒤 다시 로그인해 주세요.");

	private final HttpStatus status;
	private final String message;
}
