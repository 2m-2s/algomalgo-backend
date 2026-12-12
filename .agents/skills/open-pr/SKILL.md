---
name: open-pr
description: 현재 브랜치로 팀 컨벤션에 맞는 PR 초안을 만들고, 사람의 허락을 받은 뒤 develop 대상 PR을 생성한다
---

저장소: `2m-2s/algomalgo-backend`. PR 머지·리뷰 승인 금지.

## 1. 사전 확인 (명령을 묶어 최소 턴으로 실행)
1. 한 번의 명령으로 아래를 확인한다.
  - `git branch --show-current`: `{타입}/#{번호}-…` 형식이 아니거나 `develop`·`main`이면 중단하고 알린다.
  - `git status --short`: 커밋 안 된 변경이 있으면 알린다.
  - `git log --format="%s" develop..HEAD` 및 `git diff --stat develop...HEAD`:
    - 커밋 메시지가 `{이모지} {타입}: #{번호} - 내용` 형식이 아니면 알린다.
    - 전체 `git diff`는 출력하지 않는다(커밋 메시지로 파악이 안 될 때만 해당 파일 diff만 확인).
2. 한 번의 명령으로 이슈 제목과 본인 GitHub 아이디를 조회한다.
  - `gh issue view <번호> --json title --jq .title`
  - `gh api user --jq .login`
3. 빌드 확인: `./gradlew build -q --console=plain` 실행.
  - DB가 꺼져서 실패한 것이면 사람에게 알리고 중단한다.
  - 코드 문제로 실패하면 **실패 원인과 수정할 파일·내용을 먼저 알려 주고 사람의 확인을 받은 뒤** 수정한다. 수정 후 빌드가 통과하면 컨벤션에 맞게 `🩹 fix: #<번호> - <내용>`(버그면 `🐛 bugfix`)으로 커밋하고, 1번의 커밋·변경 요약을 갱신한다.

## 2. 초안 작성 (아직 푸시·생성 금지)
- **제목**: `{Type}/#{번호} {이슈이름}`. `Type`은 브랜치 타입의 첫 글자만 대문자(`Feat`, `Fix`, `Bugfix`, `Chore` 등). `이슈이름`은 이슈 제목에서 `[TAG] `를 뗀 것.
- **본문**: 아래 템플릿 형식으로 작성 (`closed #<번호>` 필수).
  ```markdown
  ## #️⃣ 연관된 이슈

  closed #<번호>

  ## 📝 작업 내용
  - (변경 핵심 요약)

  ## 💬 리뷰 요구사항(선택)
  - (없으면 생략)
  ```
- **설정 값**
  - Assignee: `@me`
  - Reviewer: `seongchan01, sujeongmoon, won3956, zxcfdsew` 중 본인 제외
  - Label: `feat`→`🌟feat`, `fix`·`bugfix`→`🐛fix`, `chore`→`⚙️chore`, `refactor`→`♻️refactor`, `docs`→`📄documentation` *(매핑에 없는 타입이면 `gh label list`로 확인, 없으면 건너뛰고 알린다)*

## 3. 허락 받기
제목, 본문, 설정 값을 보여 주고 "푸시하고 PR을 만들까요?"라고 묻는다. **허락이 있기 전에는 `git push`와 `gh pr create`를 하지 않는다.**

## 4. 생성 (허락 후)
1. `git push -u origin HEAD` (작업 브랜치만. `develop`·`main` 푸시와 `--force` 금지)
2. 본문을 임시 파일에 저장한 뒤 아래 명령으로 PR 생성 (생성 후 임시 파일 삭제).
   `gh pr create --repo 2m-2s/algomalgo-backend --base develop --title "<제목>" --body-file <파일> --assignee @me --reviewer <리뷰어1,리뷰어2,리뷰어3> --label "<라벨>"`
   *(라벨이 없거나 라벨 오류로 실패하면 `--label`을 빼고 생성한 뒤 알린다)*
3. PR URL을 알려 주고, "팀원 전원 리뷰 후 마지막 리뷰어가 develop에 머지"라고 상기시킨다.
