# MIG BOARD 0.1.0

AS-IS → TO-BE 업무 매핑을 관리하는 **로컬 검토용 웹 MVP**.
Oracle → Tibero, Tibero 버전 전환, 기존 솔루션 내재화의 세 트랙을
하나의 매핑 작업 흐름으로 관리하도록 설계했다. 모든 예시 데이터는 가상이다.

## 실행

Java 21, Maven 3.9+ 필요. 최초 빌드 시 Maven Central 의존성을 설치한다.

```bash
mvn clean verify
java -jar target/mig-board-0.1.0.jar
```

브라우저: http://127.0.0.1:8080

기본 바인딩은 루프백이다. 시작 시 무작위 로컬 데모 암호 3개가 콘솔에
표시된다. 고정된 로컬 테스트 암호를 사용하려면 시작 전에 각 환경 변수를
설정한다. 암호를 소스, 스크린샷, 커밋에 저장하지 않는다.

| 계정 | 역할 | 기본 권한 |
| --- | --- | --- |
| business | 업무 담당자 | 초안 등록, 자기 초안 수정, Excel 일괄 등록, DA 검토 요청 |
| da | DA 담당자 | 검토 대기 상태 승인/반려 (반려 사유 필수) |
| etl | ETL 담당자 | 승인본 조회·Excel 내려받기 |

환경 변수: `MIGBOARD_BUSINESS_PASSWORD`, `MIGBOARD_DA_PASSWORD`,
`MIGBOARD_ETL_PASSWORD`, `MIGBOARD_PORT`(기본 8080),
`MIGBOARD_DEMO_SEED`(기본 true; false로 예시 데이터 비활성화).
데모 관리 DB는 `data/mig-board.sqlite`(SQLite)이며 파일을 별도 보관한다.
시작 시 이미 등록된 데이터가 있으면 예시 데이터를 다시 넣지 않는다.

## 기능

- 세 이관 트랙 및 상태 필터, 테이블·컬럼·업무명 검색
- 업무 매핑: 원본 테이블/컬럼, 대상 테이블/컬럼, 업무명과 변환 규칙
- 초안 → 검토 요청 → 승인 또는 반려 → 초안 보완. 승인본 변경 불가.
- 각 상태 변경과 입력 내용을 버전별 스냅샷 및 변경자와 함께 기록
- 동시 수정은 버전 조건으로 감지하고 충돌 처리
- Excel 양식 / 일괄 초안 등록(텍스트 셀만, 500행, 3MB) / 승인본 Excel 내보내기
- 데이터 변환 규칙은 문서 텍스트로만 저장하며 실행하지 않음

## 소스 구조

```text
src/main/java/com/kja/migboard/
  config/         보안, 가상 테스트 데이터
  mapping/        도메인·서비스·MyBatis 인터페이스
  web/            Thymeleaf 진입점 및 REST/Excel
src/main/resources/
  application.yml 로컬 실행 환경
  schema.sql      데모 관리 DB
  mapper/         MyBatis XML
  templates/
    fragments/    사이드바·툴바·매핑 그리드·입력 팝업
    migration/    매핑 화면
  static/
    js/components/ Vue 컴포넌트
    js/mapping.js  화면 상태/API 호출
    css/common.css 공통 스타일
    vendor/       Vue 3.5.22 로컬 번들 및 MIT 라이선스
```

서버 렌더링은 Thymeleaf, 인터랙션은 Vue. 프론트엔드 별도 빌드/외부 CDN 없이 실행한다.
SQL은 MyBatis XML에서 검토 가능하며 DB값은 바인딩한다. 실제 이관/대사 엔진은 다음 단계에서
승인된 JDBC 드라이버로 별도 작성할 계획이다. 현재는 실제 Oracle/Tibero DB에 연결하지 않는다.

## 폐쇄망 / 운영 도입 전

처음에는 가상의 데이터로만 검토한다. 이 버전은 로컬 실행용이며
사내 공동사용을 위한 운영 준비가 아직 완료되지 않았다. 실제 사내 도입 전에는
승인된 중앙 DB용 스키마/마이그레이션, 조직 계정 및 개별 담당자·프로젝트별 권한,
HTTPS, 접근/감사 정책, 백업 및 복구, 대용량 검증을 적용해야 한다.
원본 DB는 조회 전용 계정으로 사용하고 실제 적재는 공식 이관 유틸리티와
승인된 실행 절차로 분리한다. 비인가 네트워크 전송 또는 업무 데이터를 이 저장소에
등록하지 않는다.

오프라인 설치는 승인된 환경에서 Java 런타임과 빌드된 JAR를 함께 준비한다.
수정 후 재빌드를 최소화하기 위해 업무 매핑 규칙은 DB·Excel로 관리하고
HTML/JavaScript와 MyBatis SQL은 화면/업무 단위로 분리한다.

## 다음 단계

- 프로젝트/환경별 분리, 개별 사용자·권한 및 승인본 릴리스 목록
- Oracle/Tibero 메타데이터 조회 및 구조 비교(조회 전용)
- 매핑 검토 시 타입·길이·정밀도 비교
- 동일 기준시점의 데이터 대사와 검증 결과 증적
- 이관 실행 순서/리허설/오류 이력
