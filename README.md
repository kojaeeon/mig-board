# MIG BOARD 0.4.0

AS-IS → TO-BE 업무 매핑을 관리하는 웹과 독립 Spring Batch 실행기. 신규 MD 이관 경로와 기존 로컬 실습 기능을 함께 제공한다.
Oracle → Tibero, Tibero 버전 전환의 두 트랙을
하나의 매핑 작업 흐름으로 관리하도록 설계했다. 모든 예시 데이터는 가상이다.

## 제품형 구조 (0.4.0)

```text
mig-common/  YAML 명세 · 변환 Strategy · 서명 · 검토 문서
mig-web/     기존 웹 + MD 설계서 등록·검토·승인·개정·서명 증적
mig-batch/   독립 Java CLI + Spring Batch chunk · JDBC adapter · 재개 · 대사
examples/    가상 Tibero→Tibero 및 Oracle→Tibero MD
```

[신규 MD 이관 사용 가이드](문서/MD_이관_배치_가이드.md)를 먼저 읽는다.
기존 컬럼 매핑과 실습 기능은 아래 호환 안내대로 사용할 수 있다.

## 실행

Java 21, Maven 3.9+ 필요. 최초 빌드 시 Maven Central 의존성을 설치한다.

```bash
mvn clean verify
java -jar mig-web/target/mig-web-0.4.0.jar
```

브라우저: http://127.0.0.1:8080

### 포함된 JDBC 드라이버

`mvn verify` 시 Maven Central에서 다음 드라이버를 받아 실행 JAR의 `BOOT-INF/lib/`에 포함한다.
별도로 클래스패스를 지정하거나 드라이버 JAR를 복사할 필요가 없다.

| DB | Maven 의존성 | 드라이버 클래스 |
| --- | --- | --- |
| Oracle | `com.oracle.database.jdbc:ojdbc17:23.26.4.0.0` | `oracle.jdbc.OracleDriver` |
| Tibero | `com.tmaxtibero:tbjdbc17:7.2.6` | `com.tmax.tibero.jdbc.TbDriver` |
| SQLite | `org.xerial:sqlite-jdbc:3.50.4.0` | `org.sqlite.JDBC` |

배포 정보: [Oracle ojdbc17](https://central.sonatype.com/artifact/com.oracle.database.jdbc/ojdbc17/23.26.4.0.0),
[Tibero tbjdbc17](https://central.sonatype.com/artifact/com.tmaxtibero/tbjdbc17/7.2.6).
버전은 `pom.xml`의 `oracle.jdbc.version`, `tibero.jdbc.version`으로 고정한다.
드라이버 클래스 로딩·URL 인식 테스트를 포함한다. 드라이버 포함과 실제 DB 접속·이관 지원은 별개이며,
기존 웹의 임의 외부 DB 실행은 미지원이다. 별도 mig-batch가 승인 MD의 한 테이블 1:1 JDBC 이관 경로를 제공하며, 실제 Oracle/Tibero 서버 연결 검증은 미수행이다.

대시보드(`/`)에서 전체 현황과 트랙별 진행률을 확인하고,
매핑 관리(`/mappings`)에서 목록 검색·등록·검토를 수행한다.
이전 버전의 지원 종료 트랙 데이터는 DB에 보존하며 목록·집계·Excel 내보내기에서 제외한다.

기본 바인딩은 루프백이다. 최초 실행 시 admin/business 계정을 관리 DB에 생성한다.
초기 암호 환경 변수가 없으면 무작위 암호를 생성해 최초 생성 로그에 표시한다.
이후에는 DB에 저장된 계정과 암호를 유지하며 환경 변수로 기존 암호를 덮어쓰지 않는다.
암호를 소스, 스크린샷, 커밋에 저장하지 않는다.

| 계정 | 역할 | 기본 권한 |
| --- | --- | --- |
| admin | 관리자 | 업무 담당자 계정 관리, Excel 업로드·다운로드, 자기 초안 수정·검토 요청, 매핑 검토·승인·반려, 연결 프로필·이관 계획·검증·수행 |
| business | 업무 담당자 | 초안 등록, 자기 초안 수정, Excel 일괄 등록, 관리자 검토 요청 |

환경 변수(최초 계정 생성용): `MIGBOARD_ADMIN_PASSWORD`, `MIGBOARD_BUSINESS_PASSWORD`. 실행 설정: `MIGBOARD_PORT`(기본 8080),
`MIGBOARD_DEMO_SEED`(기본 true; false로 예시 데이터 비활성화).
데모 관리 DB는 `data/mig-board.sqlite`(SQLite)이며 파일을 별도 보관한다.
시작 시 이미 등록된 데이터가 있으면 예시 데이터를 다시 넣지 않는다.

역할은 BUSINESS(업무 담당자), ADMIN(관리자) 두 가지만 사용한다. 기존 DA/ETL 계정은 최초 업그레이드 시 사용 중지·논리 삭제하고 과거 이력을 보존한다. 기존 관리자·업무 담당자 암호는 그대로 유지한다.

관리자 페이지는 `/admin/accounts`다. 업무 담당자 계정은 SQLite에 영구 저장하고 암호는 BCrypt로 해시한다.
수정·사용 중지·삭제 시 기존 로그인은 다음 요청에서 만료된다. 아이디 변경 후에도 매핑 소유권은 유지한다.
계정 삭제는 이력을 보존하는 논리 삭제이며 이전/삭제 아이디는 재사용하지 않는다.
자세한 설명: [업무 담당자 계정 관리](문서/업무_담당자_계정_관리.md).

Oracle·Tibero 스키마/전체 데이터사전/DDL/DB 공통 메타 추출 스크립트와 점검 도구는
[문서 폴더](문서/README.md), [메타데이터 추출 가이드](문서/메타데이터_추출_가이드.md)에 있다.
실서버 연결이 없어 해당 추출 SQL의 DB 실행 검증은 수행하지 않았다.

## 기능

- 두 이관 트랙 및 상태 필터, 테이블·컬럼·업무명 검색
- 업무 매핑: 원본 테이블/컬럼, 대상 테이블/컬럼, 업무명과 변환 규칙
- 초안 → 검토 요청 → 승인 또는 반려 → 초안 보완. 승인본 변경 불가.
- 각 상태 변경과 입력 내용을 버전별 스냅샷 및 변경자와 함께 기록
- 동시 수정은 버전 조건으로 감지하고 충돌 처리
- 관리자·업무 담당자 Excel 양식 / 일괄 초안 등록(텍스트 셀만, 500행, 3MB) / 현재 필터 목록 및 승인본 Excel 내보내기
- 관리자 업로드도 본인 소유 초안으로 저장하며 수정 → 검토 요청 → 승인 순서로 처리한다. 현재 목록 다운로드는 트랙·상태·검색어를 반영한다.
- 기존 컬럼 매핑 데이터 변환 규칙은 문서 텍스트로만 저장하며 실행하지 않음. 신규 MD 매핑은 별도 서명 승인본 경로.

## ETL / SQLite 모의 이관

관리자 계정에서 매핑 검토·승인과 다음 이관 화면을 모두 사용한다.

- `/etl/connections`: DB별 기본값으로 연결 프로필 작성 또는 ODBC DSN 설정 저장.
  암호 값 대신 환경 변수명을 저장한다. Oracle·Tibero 드라이버는 포함하며 외부 DB 접속·적재는 미구현이다.
- `/etl/plans`: 원본·대상 연결, 승인 매핑 버전, 배치 크기, 메모를 계획으로 저장.
  저장된 계획의 **삭제** 버튼으로 목록에서 제거할 수 있다. 수행 중에는 삭제할 수 없다.
  삭제는 논리 삭제이며 계획·실행 이력과 삭제자·삭제 시각을 DB에 보존한다.
  삭제한 계획은 선택·점검·수행·검증할 수 없으며, 원본·대상 데이터와 연결 프로필·매핑은 유지한다.
- `/etl/validation`: 모의 DB 사전 점검, 이관 후 건수·값 비교 검증.
- `/etl/execution`: 사전 점검을 통과한 모의 계획 수행, 수행·검증 이력 조회.

연결 프로필은 Oracle·Tibero·SQLite 선택, 호스트·포트·DB명 입력으로 작성한다.
Oracle은 서비스명/SID를 선택하고, SQLite는 파일 경로, ODBC는 DSN 이름을 입력한다.
생성된 URL과 기본 드라이버를 미리 확인할 수 있고, 고급 URL은 직접 입력할 수 있다.
등록된 프로필의 **복사해서 작성**으로 값을 불러와 새 프로필로 저장한다.
기존 URL 기반 프로필도 유지하며, 기본 형식으로 해석할 수 없는 URL은 직접 입력 모드로 복사한다.
모의 연결을 복사한 일반 프로필에는 모의 수행 권한이 부여되지 않는다.
JDBC URL 기본 형식은 [Oracle 문서](https://docs.oracle.com/en/database/oracle/oracle-database/19/jjdbc/data-sources-and-URLs.html)와
[Tibero 문서](https://support.tibero.com/hc/en-us/articles/13803295594511-dbeaver-Tibero-Integration-Method)를 참고한다.

실습 순서:

1. 이관 계획에서 **SQLite 실습 계획 만들기**를 누른다.
2. UUID별 독립된 원본·대상 파일(`data/demo/`)과 합성 계좌번호 12건,
   `demo-fixture`가 작성·승인한 실습 전용 매핑, 이관 계획이 생성된다.
3. **이관 검증으로 이동 → 사전 점검 실행**으로 모의 원본과 빈 대상을 확인한다.
4. **이관 수행으로 이동 → 모의 이관 수행**으로 배치 복사를 실행한다.
5. 검증 화면에서 **건수·값 비교 검증**을 실행하면 원본 12건, 대상 12건,
   불일치 0건과 앞자리 0 보존 결과를 확인할 수 있다.

검증 화면의 **원본·대상 데이터 비교**에서 실제 계좌번호 값을 나란히 조회한다.
계좌번호를 기준으로 일치·대상에 없음·대상에만 존재를 구분하며,
계좌번호 검색과 **차이만 보기**를 지원한다. 수행 전에도 빈 대상과 원본을 확인할 수 있다.
이 표는 조회 시각의 현재 DB 데이터이며, 과거 검증 이력은 별도로 유지한다.

모의 수행은 전용 계좌번호 매핑의 문자열 복사만 지원한다. 원본 연결은 조회 전용으로
열고, 대상 적재는 단일 트랜잭션으로 처리해 실패 시 전체 롤백한다.
완료 계획은 재실행하지 않으며 새 실습 계획으로 반복한다.
검증의 불일치 수는 원본에만 있거나 대상에만 있는 계좌번호 값의 합계다.
계획·연결·이력은 관리 SQLite에 저장되어 서버 재시작 후에도 남는다.
테스트는 `target/etl-tests/`에 모의 파일을 생성한다.

## 소스 구조

```text
mig-web/src/main/java/com/kja/migboard/
  config/         보안, 가상 테스트 데이터
  mapping/        도메인·서비스·MyBatis 인터페이스
  etl/            ETL 서비스·연결 프로필·관리/모의 DB MyBatis 인터페이스
  web/            Thymeleaf 진입점 및 REST/Excel
mig-web/src/main/resources/
  application.yml 로컬 실행 환경
  schema.sql      데모 관리 DB
  mapper/MappingMapper.xml    업무 매핑 SQL
  mapper/EtlMapper.xml        ETL 관리 DB SQL
  mapper/demo/DemoDataMapper.xml  모의 DB 생성·조회·배치 적재·조회 전용 설정 SQL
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
애플리케이션 쿼리는 MyBatis XML에 분리하며 입력값은 `#{...}`로 바인딩한다.
관리 DB 매퍼는 Spring 트랜잭션을 사용한다. 모의 DB는 `DemoSqlSessions`에서
파일별 독립 세션을 열고 `mapper/demo/DemoDataMapper.xml`만 로딩한다.
모의 대상 적재는 MyBatis BATCH 실행기와 명시적 commit/rollback을 사용한다.
SQLite 모의 이관과 전용 로컬 Oracle Free 스키마 이관을 수행한다. 임의의 Oracle/Tibero 프로필 및 ODBC 실행은 지원하지 않는다.

## 폐쇄망 / 운영 도입 전

처음에는 가상의 데이터로만 검토한다. 이 버전은 로컬 실행용이며
사내 공동사용을 위한 운영 준비가 아직 완료되지 않았다. 신규 배치도 실서버/대용량/장애 대응 검토가 필수다. 실제 사내 도입 전에는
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

## Oracle Free 로컬 스키마 실습

Windows용 Oracle AI Database 26ai Free에 `MIG_SOURCE`, `MIG_TARGET` 스키마를 구성해 실제 JDBC 복사를 테스트할 수 있다.
계좌번호·고객명·금액·날짜·NULL을 포함한 합성 데이터 12건을 복사하고 건수·값·SHA-256 체크섬을 비교한다.
설치·스키마 준비·서버 시작·재실습 방법은 [Oracle Free 실습 안내](문서/oracle-free/README.md)를 따른다.
Oracle 실습 SQL은 `mapper/oracle/OracleSandboxMapper.xml`에서 관리한다. 임의의 운영 DB 실행은 지원하지 않는다.


## 0.4.0 컬럼 변환 엔진
- format 1.0 승인본 그대로 실행 가능. format 1.1에서는 동일 이름·타입·NULL 정의의 자동 복사, 명시적 변경 및 사유가 있는 제외.
- CONCAT/SPLIT, 문자열, Decimal 산술, 엄격 날짜 변환, 조건/코드표, NULL 기본값. 다중 입력 및 SPLIT 다중 출력, 모든 대상 컬럼의 중복·누락 차단.
- 웹은 해결된 전체 매핑 그리드와 자동/명시/제외 분류, format 1.1 고급 YAML 구간 편집 및 기존 승인 이력을 제공. 승인 확정 MD 다운로드는 자동 규칙까지 펼친 명세서이며 실행용 서명 JSON과 별개.
- [컬럼 변환 규칙 가이드](문서/컬럼_변환_규칙_가이드.md), [합성 실습 MD](examples/03_oracle_to_tibero_COLUMN_TRANSFORM.md).
- `lab-init ./local-lab/ct column-transform`으로 별도 H2 실습. 실제 Oracle/Tibero 성능·호환성은 별도 검증 필요.


## 0.4.0 AS-IS 메타 / TO-BE DDL
- [메타·DDL 가이드](문서/ASIS_메타_TOBE_DDL_가이드.md): 읽기 전용 원본 데이터사전 수집 및 SQLite 스냅샷, 매핑 등록/수정/승인 검증과 기준 개정 고정.
- TO-BE는 승인된 MD의 전체 정의에서 검토용 CREATE TABLE/PK/CHECK/INDEX SQL을 생성. 실제 대상 DB가 존재하지 않아도 가능하며 자동 실행하지 않음.
- 신규 개인 실습 전에 `MIGBOARD_CATALOG_ALLOW_LAB=true`와 `examples/catalog/`의 합성 메타 등록 필수. 실 DB 호환성은 별도 검증.
