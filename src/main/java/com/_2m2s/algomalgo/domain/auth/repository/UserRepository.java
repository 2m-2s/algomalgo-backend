package com._2m2s.algomalgo.domain.auth.repository;

import com._2m2s.algomalgo.domain.auth.entity.AccountStatus;
import com._2m2s.algomalgo.domain.auth.entity.User;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** FUNC-AUTH-002 서비스 계정의 영속화와 GitHub ID 조회를 담당함. */
public interface UserRepository extends JpaRepository<User, Long> {

	// FUNC-AUTH-002: 검증된 GitHub 고유 ID와 연결된 서비스 계정을 조회함.
	Optional<User> findByGithubId(long githubId);

	// FUNC-AUTH-005, FUNC-AUTH-006: 계정 상태와 세션 발급 버전이 모두 일치하는지 확인함.
	boolean existsByIdAndStatusAndSessionVersion(long id, AccountStatus status, long sessionVersion);

	// FUNC-AUTH-002: 계정 상태 확인과 프로필 갱신이 끝날 때까지 해당 행을 잠금.
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select u from User u where u.githubId = :githubId")
	Optional<User> findByGithubIdForUpdate(@Param("githubId") long githubId);

	// FUNC-AUTH-003: 같은 GitHub 계정이 동시에 등록돼도 새 계정은 한 건만 저장함.
	@Modifying
	@Query(value = """
			INSERT INTO users (github_id, github_login, nickname, user_img_url, email)
			VALUES (:githubId, :githubLogin, :nickname, :profileImageUrl, :email)
			ON CONFLICT (github_id) DO NOTHING
			""", nativeQuery = true)
	void insertIfAbsent(@Param("githubId") long githubId, @Param("githubLogin") String githubLogin,
			@Param("nickname") String nickname, @Param("profileImageUrl") String profileImageUrl,
			@Param("email") String email);
}
