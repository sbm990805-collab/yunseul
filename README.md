# 윤슬 Yunseul

관계자의 희망 일정과 변경 사항을 한곳에서 확인하는 공유 일정 조율 앱

[日本語の説明](README.ja.md)

## 주요 기능

- 초대·승인·6자리 PIN과 최대 100명 참여 제한
- 일정 중복 표시, 희망일 투표, 공지·대화·개인 메모
- 변경 이력·삭제 복구·확정 보고의 변경 승인
- 월별 PDF·엑셀·ZIP 백업과 격리된 2시간 체험

## 기술과 구조

Java 21 · HTML · CSS · JavaScript · Python ReportLab

브라우저 → Java HttpServer → 권한·버전 검사 → 직렬화 파일 저장

주요 파일: `src/Main.java / Features.java / Operations.java / Planning.java / ExcelReport.java`

## 실행

필요 환경: Java 21 이상, Python 3와 ReportLab; 프런트 검사에는 Node.js.

```sh
./setup-pdf.command
./run.command
```

브라우저에서 http://127.0.0.1:8080/ 를 엽니다.

## 검사

```sh
./검증.command
```

## 현재 범위

Java 21 HttpServer와 파일 저장을 사용하며 Spring Boot·JPA·SQL DB는 사용하지 않습니다. 실제 군 시스템·상급부대 자동 전송·100명 동시 접속 검증은 구현 실적으로 주장하지 않습니다.

## 제작 과정과 기여

기능과 우선순위, 화면 흐름과 개선 방향을 정하고 생성형 AI를 활용해 구현·수정을 진행한 개인 프로젝트입니다. 프로젝트의 구현 기능과 본인이 직접 작성·수정·설명할 수 있는 범위를 구분합니다. 실제 운영사·군 시스템의 공식 서비스가 아닙니다.

## GitHub Pages

`docs/index.html`은 별도의 서버가 필요 없는 소개 페이지입니다. 공개 저장소에서 Settings → Pages → Deploy from a branch → main → /docs로 게시할 수 있습니다. GitHub Pages는 이 앱의 Java·Node.js·Python 서버와 DB를 실행하지 않으므로, 소개 페이지 공개와 앱 전체 배포는 구분합니다. 기본 github.io 주소를 쓰며 유료 도메인이나 별도 호스팅을 설정하지 않습니다.

## 공개 소스 범위

실제 DB·예약·일정·대화·API 키·로그·브라우저 기록·기존 백업·환경 설정·화면 캡처는 제외했습니다. 새 환경에서 데이터를 새로 생성합니다. 실제 개인 데이터가 생기는 `data`, `.local`, `.state`는 `.gitignore`로 제외합니다.

코드 전체에 새 배포 라이선스를 부여하지 않았습니다. 외부 사진·폰트·의존성은 해당 출처와 라이선스가 따로 적용됩니다. `THIRD_PARTY_NOTICES.md`를 확인하세요.

## 최초 관리자와 무료 체험

첫 실행은 화면의 체험 모드로 시연할 수 있습니다. 새 실제 캘린더 관리자를 만들 때는 본인이 정한 이름과 12자 이상의 비밀번호를 `CALENDAR_BOOTSTRAP_NAME`, `CALENDAR_BOOTSTRAP_PASSWORD` 환경 변수에 직접 설정합니다. 실제 비밀번호를 소스·명령 기록·Git에 넣지 마세요. 서버는 단일 로컬 인스턴스와 파일 저장 구조입니다.

엑셀 템플릿은 예시 제목과 빈 행만 남긴 공개용 서식입니다. 실제 일정은 포함하지 않습니다.
