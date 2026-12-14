package com._2m2s.algomalgo.domain.auth.controller;

import com._2m2s.algomalgo.domain.auth.service.GitHubOAuthHttpService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** FUNC-AUTH-001, FUNC-AUTH-002 GitHub OAuth 시작 요청과 콜백을 받음. */
@RestController
public class GitHubOAuthController {

	private final GitHubOAuthHttpService oauth;

	public GitHubOAuthController(GitHubOAuthHttpService oauth) {
		this.oauth = oauth;
	}

	// FUNC-AUTH-001: 일반 로그인 시작 요청을 인증 서비스에 맡김.
	@GetMapping("/oauth2/authorization/github")
	public void authorize(HttpServletRequest request, HttpServletResponse response) throws IOException {
		oauth.handleAuthorizationStart(request, response);
	}

	// FUNC-AUTH-002: 콜백 검증과 로그인 세션 발급을 인증 서비스에 맡김.
	@GetMapping("/login/oauth2/code/github")
	public void callback(HttpServletRequest request, HttpServletResponse response) throws IOException {
		oauth.handleLoginCallback(request, response);
	}
}
