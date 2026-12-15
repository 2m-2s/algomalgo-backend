package com._2m2s.algomalgo.domain.auth.entity;

import com._2m2s.algomalgo.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** FUNC-AUTH-002, FUNC-AUTH-003 GitHub 계정과 연결된 서비스 계정 정보를 보관함. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "users")
public class User extends BaseTimeEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "github_id", nullable = false, unique = true, updatable = false)
	private long githubId;

	@Column(name = "github_login", nullable = false, length = 255)
	private String githubLogin;

	@Column(nullable = false, length = 255)
	private String nickname;

	@Column(length = 320)
	private String email;

	@Column(name = "user_img_url", nullable = false, columnDefinition = "text")
	private String profileImageUrl;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.NAMED_ENUM)
	@Column(nullable = false, columnDefinition = "account_status")
	private AccountStatus status = AccountStatus.ACTIVE;

	@Column(name = "session_version", nullable = false)
	private long sessionVersion;

	@Column(name = "active_lease_version", nullable = false)
	private long activeLeaseVersion;

	@Column(name = "learning_source_version", nullable = false)
	private long learningSourceVersion;

	@Column(name = "last_manual_sync_accepted_at")
	private Instant lastManualSyncAcceptedAt;

	@Column(name = "withdrawn_at")
	private Instant withdrawnAt;

	// FUNC-AUTH-003: 검증된 GitHub 프로필로 계정을 만들고 초기 닉네임을 GitHub 계정명으로 설정함.
	public User(long githubId, String githubLogin, String profileImageUrl, String publicEmail) {
		this.githubId = githubId;
		this.githubLogin = githubLogin;
		this.nickname = githubLogin;
		this.email = publicEmail;
		this.profileImageUrl = profileImageUrl;
	}

	// FUNC-AUTH-002: 검증된 새 값이 있는 GitHub 프로필 항목만 갱신함.
	public void refreshGithubProfile(String githubLogin, String profileImageUrl) {
		if (githubLogin != null) {
			this.githubLogin = githubLogin;
		}
		if (profileImageUrl != null) {
			this.profileImageUrl = profileImageUrl;
		}
	}
}
