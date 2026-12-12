# AlgoMalgo 백엔드 — 에이전트 작업 규칙

GitHub에 Push한 알고리즘 풀이를 자동 분석해 문제·풀이·알고리즘을 관계로 잇고 Algorithm Map으로 보여주는 서비스의 백엔드.

## 스택
- Java 25 · Spring Boot 4.2 · Gradle(Groovy, 단일 모듈)
- Spring Data JPA · PostgreSQL 16 · Flyway · Redis 7(Spring Session)
- Spring Security + GitHub OAuth, 세션 쿠키 인증 (JWT 아님)
- 설정 파일 `src/main/resources/application.yml`

## 명령
- 빌드: `./gradlew build` / 실행: `docker compose up -d` 후 `./gradlew bootRun` (루트에 `.env` 필요)
- 테스트: `./gradlew test` / 한 클래스만: `./gradlew test --tests '*클래스명'`
- 테스트는 실행 중인 PostgreSQL·Redis와 `.env`가 있어야 돈다. DB가 꺼져 있어서 실패한 것이면 사람에게 알린다.
- 작업이 끝나면 `./gradlew build`가 통과하는지 확인한다.

## 먼저 읽을 문서
| 이럴 때 | 읽을 파일 |
| --- | --- |
| 클래스를 만들거나 위치를 정할 때, 다른 도메인 데이터가 필요할 때 | `docs/architecture.md` (도메인 목록, 계층 규칙, facade, 패키지, API 경로) |
| 기능을 구현할 때 | 이슈에 적힌 기능 ID의 `docs/features/<도메인>/FUNC-<도메인>-<번호>.md` |
| API를 구현할 때 (Controller·DTO·응답) | 이슈에 적힌 API ID의 `docs/apis/<도메인>/API-<도메인>-<번호>.md` + 공통 규약 `docs/apis/conventions.md` (응답 형식, 공통 에러 코드, 인증, 시간·ID 형식) |
| API 명세에 적힌 에러 코드를 구현할 때 | 그 코드가 있는 `docs/apis/<도메인>/error-codes.md`. 어느 도메인 파일인지 모르면 코드 이름으로 `docs/apis/` 아래 `error-codes.md`들을 검색한다 |
| 이슈나 PR을 만들 때 | `.agents/skills/create-issue/SKILL.md`, `.agents/skills/open-pr/SKILL.md` |
- `docs/features/`, `docs/apis/` 폴더 전체는 읽지 않는다. 이슈에 적힌 ID의 파일과 필요한 도메인의 `error-codes.md`만 읽고, 파일이 없으면 추측하지 말고 묻는다. 폴더 이름은 ID의 도메인을 소문자로 쓴다. 예: `FUNC-AUTH-001` → `docs/features/auth/FUNC-AUTH-001.md`
- 루트 패키지 `com._2m2s.algomalgo`, 도메인형 구조 `domain/<도메인>/...` + 공통 `global/`

## 코드 스타일
- 네이버 캠퍼스 핵데이 Java 코딩 컨벤션을 따른다 (탭 들여쓰기, 한 줄 최대 120자). 주변 코드의 스타일에 맞춘다.
- 클래스·메서드 주석에 근거 기능 ID를 적는다. 예: `// FUNC-SOLUTIONS-003`

## DB
- JPA `ddl-auto`는 validate. 스키마는 SQL 파일로만 바꾼다. (지금은 Flyway가 임시로 꺼져 있고 `schema.sql`만 실행된다.)
- `open-in-view: false`. 지연 로딩은 Service 트랜잭션 안에서 끝낸다. 목록 조회는 N+1을 확인한다.

## 보안
- `.env`, 비밀번호, 토큰, 세션 ID를 코드·로그·커밋·프롬프트에 넣지 않는다. 새 환경변수는 `.env.example`에 이름만 추가한다.
- 사용자 데이터 조회·수정은 항상 로그인 사용자 본인 것인지 확인한다.
- 명령 권한 규칙은 `.claude/settings.json`과 `.codex/rules/default.rules` 두 곳에 있다. 한쪽을 바꾸면 다른 쪽도 같이 바꾼다.

## Git (팀 컨벤션)
- 이슈는 사람이 템플릿(Feat/Fix/Chore)으로 만들거나, 에이전트가 같은 템플릿 형식으로 직접 만들 수 있다. 에이전트가 만들 때는 먼저 제목, 본문, 라벨 초안을 사람에게 보여 주고 허락을 받은 뒤에 `gh issue create`를 실행한다. 허락 없이 이슈를 만들지 않는다. 제목은 `[FEAT] 이슈이름` / `[FIX] 이슈이름` / `[CHORE] 이슈이름`. 작업은 이슈 번호가 있어야 시작한다.
- Git Flow. `main`(배포) ← `develop` ← 작업 브랜치. main에는 머지하지 않고 develop 기준으로 개발한다. main·develop에 직접 push 금지.
- 브랜치: `{타입}/{#이슈번호}-이슈이름-영문으로-작성` 예: `feat/#27-solution-list`. 이슈당 브랜치 하나. 머지 후 원격 브랜치는 자동 삭제된다. 수정사항이 생기면 새 이슈를 만들거나, 이슈를 다시 열고 같은 이름의 브랜치로 작업한다.
- 커밋: `{이모지} {타입}: #{이슈번호} - 내용` (이모지 필수, 아래 표의 이모지를 그대로 쓴다)
  예: `🌟 feat: #27 - 포인트 사용 내역 조회`, `⚙️ chore: #1 - application 및 docker-compose.yml 설정`

| 타입 | 의미 |
|---|---|
| 🌟 feat | 해당 파일에 새로운 기능이 생김 |
| 🎉 add | 없던 파일 생성, 초기 세팅 |
| 🐛 bugfix | 버그 수정 |
| ♻️ refactor | 코드 리팩토링 |
| 🩹 fix | 코드 수정 |
| 🚚 move | 파일 옮김·정리 |
| 🔥 del | 기능·파일 삭제 |
| 🍻 test | 테스트 코드 작성 |
| 💄 style | css |
| 🙈 gitfix | .gitignore 수정 |
| 📄 docs | 문서 수정 |
| ⚙️ chore | 빌드·패키지 매니저 수정, 환경 세팅·유지보수 |

- 타입 선택 기준
  - 커밋은 변경의 성격에 맞는 타입을 쓴다. 버그를 고치면 `bugfix`, 그 외 코드 수정은 `fix`.
  - 브랜치와 PR 제목의 타입은 그 작업의 대표 타입(커밋 중 가장 중심이 되는 타입)을 쓴다. 예: `feat/#27-…`, PR `Feat/#27 …`. 한 브랜치 안에서 커밋 타입이 섞여도 된다.
  - 이슈 제목 태그는 템플릿이 있는 `[FEAT]`, `[FIX]`, `[CHORE]`만 쓴다.
- PR: base는 `develop`. 제목 `{타입}/{#이슈번호} 이슈이름` 예: `Feat/#27 풀이 목록 조회`. 본문은 PR 템플릿을 채우고 `closed #27`을 반드시 넣는다(머지 후 이슈 자동 종료).
- PR 설정: Assignees는 본인, Reviewers는 본인을 뺀 BE 팀원, Labels는 PR 목적에 맞게.
- 머지: 팀원 전원이 코드리뷰(Approve)를 마친 뒤, 마지막에 리뷰한 사람이 develop에 머지한다. 에이전트는 PR 머지를 하지 않는다.

## 먼저 사람에게 물어볼 것
- 의존성 추가, 공통 응답 형식 변경
- 에러 코드 표에 없는 새 에러 코드 추가, 기존 코드의 의미 변경
- 새 도메인 추가·삭제·이름 변경, 패키지 구조 변경
- 다른 도메인의 facade 메서드 추가·시그니처 변경, 도메인 사이 호출 방향 변경
- `docs/`에 적힌 규칙을 바꾸는 일
- 명세와 다르게 만들어야 하는 경우 (API 경로 포함)
- 이 파일과 docs에 없는 규칙이 필요한 경우: 추측해서 만들지 않는다.

## 하지 말 것
- 테스트를 지우거나 `@Disabled`로 꺼서 통과시키기
- 커밋된 Flyway `V` 파일 수정 (새 번호로 추가)
- 사람의 허락 없이 이슈 생성, PR 생성, 머지. main·develop 직접 push, 리뷰 승인도 사람이 한다
