package com._2m2s.algomalgo.domain.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com._2m2s.algomalgo.domain.auth.dto.GitHubLoginProfile;
import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.entity.AccountStatus;
import com._2m2s.algomalgo.domain.auth.entity.User;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.domain.auth.repository.UserRepository;
import com._2m2s.algomalgo.global.config.JpaAuditingConfig;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ JpaAuditingConfig.class, GitHubLoginAccountService.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class GitHubLoginAccountServiceTest {

	private static final String ORIGINAL_AVATAR = "https://example.test/old.png";

	private final long githubId = ThreadLocalRandom.current().nextLong(1L << 53, Long.MAX_VALUE);

	@Autowired
	private GitHubLoginAccountService accounts;

	@Autowired
	private UserRepository users;

	@Autowired
	private JdbcTemplate jdbc;

	@AfterEach
	void removeTestAccount() {
		jdbc.update("DELETE FROM users WHERE github_id = ?", githubId);
	}

	// FUNC-AUTH-003: 이메일 없이 신규 계정을 등록하고 세션 발급에 필요한 두 값을 반환하는지 확인함.
	@Test
	void createsNewAccount() {
		LoginAccount login = accounts.resolve(profile("original", ORIGINAL_AVATAR, null));
		User account = users.findByGithubId(githubId).orElseThrow();

		assertEquals(account.getId().longValue(), login.userId());
		assertEquals(0L, login.sessionVersion());
		assertEquals("original", account.getNickname());
		assertNull(account.getEmail());
	}

	// FUNC-AUTH-002: 재로그인 시 새 프로필 값만 반영하고 누락된 값과 서비스 닉네임을 유지하는지 확인함.
	@Test
	void updatesOnlyPresentGithubProfileFields() {
		LoginAccount original = accounts.resolve(profile("original", ORIGINAL_AVATAR, "public@example.test"));
		jdbc.update("UPDATE users SET nickname = ? WHERE github_id = ?", "chosen-nickname", githubId);
		jdbc.update("UPDATE users SET session_version = ? WHERE github_id = ?", 4L, githubId);

		LoginAccount next = accounts.resolve(profile("updated", null, "other@example.test"));
		User account = users.findByGithubId(githubId).orElseThrow();

		assertEquals(original.userId(), next.userId());
		assertEquals(4L, next.sessionVersion());
		assertEquals("updated", account.getGithubLogin());
		assertEquals(ORIGINAL_AVATAR, account.getProfileImageUrl());
		assertEquals("chosen-nickname", account.getNickname());
		assertEquals("public@example.test", account.getEmail());

		String newAvatar = "https://example.test/new.png";
		accounts.resolve(profile(null, newAvatar, null));
		User refreshed = users.findByGithubId(githubId).orElseThrow();
		assertEquals("updated", refreshed.getGithubLogin());
		assertEquals(newAvatar, refreshed.getProfileImageUrl());
	}

	// FUNC-AUTH-002: 탈퇴 또는 삭제 중인 계정의 일반 로그인을 거절하는지 확인함.
	@ParameterizedTest
	@EnumSource(value = AccountStatus.class, names = { "WITHDRAWN", "PURGING" })
	void rejectsInactiveAccount(AccountStatus status) {
		accounts.resolve(profile("original", ORIGINAL_AVATAR, null));
		jdbc.update("UPDATE users SET status = CAST(? AS account_status), withdrawn_at = now() WHERE github_id = ?",
				status.name(), githubId);

		var error = assertThrows(BusinessException.class,
				() -> accounts.resolve(profile("updated", ORIGINAL_AVATAR, null)));

		assertEquals(GlobalErrorCode.ACCOUNT_WITHDRAWN, error.getErrorCode());
		assertEquals("original", users.findByGithubId(githubId).orElseThrow().getGithubLogin());
	}

	// FUNC-AUTH-003: 필수 프로필이 없으면 신규 계정을 만들지 않는지 확인함.
	@Test
	void rejectsIncompleteProfileForNewAccount() {
		var error = assertThrows(BusinessException.class,
				() -> accounts.resolve(profile("original", null, null)));

		assertEquals(AuthErrorCode.GITHUB_PROFILE_INCOMPLETE, error.getErrorCode());
		assertTrue(users.findByGithubId(githubId).isEmpty());
	}

	// FUNC-AUTH-002, FUNC-AUTH-003: 독립 트랜잭션의 동시 가입이 같은 계정을 반환하는지 확인함.
	@Test
	void concurrentLoginsReuseOneAccount() throws Exception {
		GitHubLoginProfile profile = profile("original", ORIGINAL_AVATAR, null);
		var start = new CountDownLatch(1);

		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> {
				start.await();
				return accounts.resolve(profile);
			});
			var second = executor.submit(() -> {
				start.await();
				return accounts.resolve(profile);
			});

			start.countDown();
			assertEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
		}

		assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE github_id = ?", Long.class, githubId));
	}

	private GitHubLoginProfile profile(String githubLogin, String profileImageUrl, String publicEmail) {
		return new GitHubLoginProfile(githubId, githubLogin, profileImageUrl, publicEmail);
	}
}
