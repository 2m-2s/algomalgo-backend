package com._2m2s.algomalgo.domain.auth.controller;

import com._2m2s.algomalgo.domain.auth.service.GitHubOAuthHttpService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** FUNC-AUTH-002 GitHub에서 돌아온 OAuth 콜백을 받음. */
@RestController
public class GitHubOAuthController {

	private final GitHubOAuthHttpService oauth;

	public GitHubOAuthController(GitHubOAuthHttpService oauth) {
		this.oauth = oauth;
	}

	// FUNC-AUTH-002: 콜백 검증과 로그인 세션 발급을 인증 서비스에 맡김.
	@GetMapping("/login/oauth2/code/github")
	public void callback(HttpServletRequest request, HttpServletResponse response) throws IOException {
		oauth.handleLoginCallback(request, response);
	}
}
