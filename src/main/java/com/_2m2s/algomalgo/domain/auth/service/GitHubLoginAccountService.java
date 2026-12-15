package com._2m2s.algomalgo.domain.auth.service;

import com._2m2s.algomalgo.domain.auth.dto.GitHubLoginProfile;
import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.entity.AccountStatus;
import com._2m2s.algomalgo.domain.auth.entity.User;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.domain.auth.repository.UserRepository;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** FUNC-AUTH-002, FUNC-AUTH-003 일반 GitHub 로그인에 사용할 서비스 계정을 확정함. */
@Service
public class GitHubLoginAccountService {

	private final UserRepository users;

	public GitHubLoginAccountService(UserRepository users) {
		this.users = users;
	}

	// FUNC-AUTH-002: GitHub ID로 계정을 확인하고 활성 계정의 프로필을 갱신함.
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public LoginAccount resolve(GitHubLoginProfile profile) {
		Long githubId = profile.githubId();
		if (githubId == null || githubId <= 0) {
			throw new BusinessException(AuthErrorCode.GITHUB_PROFILE_INCOMPLETE);
		}

		User account = users.findByGithubIdForUpdate(githubId)
				.orElseGet(() -> createIfAbsent(profile));

		if (account.getStatus() != AccountStatus.ACTIVE) {
			throw new BusinessException(GlobalErrorCode.ACCOUNT_WITHDRAWN);
		}

		account.refreshGithubProfile(profile.githubLogin(), profile.profileImageUrl());
		return new LoginAccount(account.getId(), account.getSessionVersion());
	}

	// FUNC-AUTH-003: 필수값을 확인하고 동시 요청에서 이미 생성됐다면 해당 계정을 다시 조회함.
	private User createIfAbsent(GitHubLoginProfile profile) {
		if (profile.githubLogin() == null || profile.profileImageUrl() == null) {
			throw new BusinessException(AuthErrorCode.GITHUB_PROFILE_INCOMPLETE);
		}

		User newAccount = new User(profile.githubId(), profile.githubLogin(),
				profile.profileImageUrl(), profile.publicEmail());
		users.insertIfAbsent(newAccount.getGithubId(), newAccount.getGithubLogin(), newAccount.getNickname(),
				newAccount.getProfileImageUrl(), newAccount.getEmail());

		return users.findByGithubIdForUpdate(newAccount.getGithubId())
				.orElseThrow(() -> new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR));
	}
}
