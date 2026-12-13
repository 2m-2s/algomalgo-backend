package com._2m2s.algomalgo.domain.auth.exception;

import com._2m2s.algomalgo.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** FUNC-AUTH-003 GitHub OAuth 실패 리다이렉트에 사용하는 인증 오류 코드임. */
@Getter
@RequiredArgsConstructor
public enum AuthErrorCode implements ErrorCode {

	GITHUB_PROFILE_INCOMPLETE(
			HttpStatus.FOUND,
			"GitHub 가입에 필요한 정보를 확인할 수 없습니다. GitHub 프로필의 필수 정보를 확인한 뒤 다시 로그인해 주세요.");

	private final HttpStatus status;
	private final String message;
}
