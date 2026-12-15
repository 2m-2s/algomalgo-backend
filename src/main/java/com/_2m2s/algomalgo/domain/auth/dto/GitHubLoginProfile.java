package com._2m2s.algomalgo.domain.auth.dto;

import org.springframework.util.StringUtils;

/** FUNC-AUTH-002, FUNC-AUTH-003 검증된 GitHub 로그인 프로필을 전달함. */
public record GitHubLoginProfile(Long githubId, String githubLogin, String profileImageUrl, String publicEmail) {

	// FUNC-AUTH-003: 비어 있거나 저장할 수 없는 프로필 값을 누락으로 처리함.
	public GitHubLoginProfile {
		githubLogin = optionalText(githubLogin, 255);
		profileImageUrl = StringUtils.hasText(profileImageUrl) ? profileImageUrl : null;
		publicEmail = optionalText(publicEmail, 320);
	}

	private static String optionalText(String value, int maxLength) {
		return StringUtils.hasText(value) && value.codePointCount(0, value.length()) <= maxLength ? value : null;
	}
}
