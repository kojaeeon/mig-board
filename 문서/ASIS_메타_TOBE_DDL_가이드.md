# Mig Board 0.4.0 — AS-IS 카탈로그, TO-BE DDL

## 설계

```text
Oracle/Tibero 원본 사전 (조회 전용)
  → 메타 JSON / 웹 직접 수집
  → SQLite meta_snapshot → meta_table → meta_column
  → MD 등록 시 원본 실제 정의와 대조
  → 검토 요청 → 승인 (기준 스냅샷 고정)
  → 승인 확정 MD + TO-BE CREATE TABLE/INDEX SQL
  → DBA 별도 검토 및 대상 생성
  → 실행용 서명 JSON → mig-batch check → run → verify
```

대상 DB는 아직 존재하지 않아도 설계·검토·승인 및 DDL 생성이 가능하다.
TO-BE 컬럼은 승인된 MD의 정의가 기준이며 실제 대상 메타는 배치 check에서 별도로 검증한다.
실제 이관 전에 양쪽 정확한 JDBC 버전 문자열을 승인 MD에 설정해야 한다. 대상의 버전이 미확정이면 DDL 설계는 가능하지만 실제 배치 실행은 차단된다.

## 1. 웹 메타 관리

웹 사이드바 **AS-IS 메타 관리**. 관리자만 수집 및 JSON 등록/전체 JSON 다운로드를 할 수 있다.
현재 메타 검증은 신규 MD 설계서/승인 경로에 적용하며 기존 컬럼 매핑 실습 메뉴는 호환용으로 유지한다.
업무 담당자는 테이블 목록/검색/테이블 정의서 열람 및 테이블별 Markdown 다운로드 가능.
공통 사내 메타 카탈로그이며 업무 행은 저장하지 않는다. 프로젝트별 접근 분리가 필요한 경우 운영 배포 전 추가 권한 정책을 설정해야 한다.

SQLite 신규 테이블:
- `meta_snapshot`: DB 프로필, 종류, 정확한 버전, 스키마, 수집/등록 시각, 등록자, 방법, 전체 SHA-256, 원본 JSON.
- `meta_table`: 스냅샷별 테이블과 단위 정의 JSON, SHA-256.
- `meta_column`: 순번·컬럼·데이터 타입·BYTE/CHAR·정밀도·스케일·NULL·기본값·주석.
- `md_revision_catalog`: MD 개정본과 검증 기준 AS-IS 스냅샷, 테이블 SHA-256 연결.

PK 순서, 인덱스/제약조건 목록, 이름·상태·구성 컬럼은 테이블 정의 JSON에 포함된다.
DB의 실제 CHECK 식/가상 컬럼/트리거/파티션/LOB 세부 속성, 인덱스 표현식, 전체 권한/시퀀스/프로시저 등은 이 카탈로그의 지원 범위가 아니다.
기존 SQLite는 유지한다. 새 버전 시작 전 웹을 중지하고 DB 파일과 WAL 존재 여부를 확인하여 백업한다.

최신의 **완전히 등록된** 스냅샷이 프로필+스키마 기준이 된다. 이전 스냅샷은 변경하거나 삭제하지 않는다. 현재 기준보다 오래된 수집 시각의 파일을 새 최신 기준으로 등록할 수 없다.
같은 프로필/스키마가 다른 DB 종류 또는 합성/실제 모드로 바뀌면 거부하므로 새 프로필을 만들어야 한다.
수집 계정에 보이지 않는 객체는 카탈로그에 포함할 수 없다. 실제 대상 계정의 권한과 DBA의 기준 객체 목록을 먼저 확인하고, DDL이 동시 변경되지 않는 구간에 수집한다.

## 2. 실제 DB 읽기 전용 수집

웹 실행 호스트의 운영자 환경변수 예시 (승인된 테스트 DB, 실제 정보 아님):

```powershell
$env:MIGBOARD_CATALOG_PROFILES = 'ORACLE_OLD,TIBERO_OLD'
$env:MIG_META_ORACLE_OLD_ENGINE = 'ORACLE'
$env:MIG_META_ORACLE_OLD_SCHEMAS = 'LEGACY_SALES'
$env:MIG_META_ORACLE_OLD_URL = 'jdbc:oracle:thin:@//localhost:1521/TESTSERVICE'
$env:MIG_META_ORACLE_OLD_USER = 'METADATA_READER'
# MIG_META_ORACLE_OLD_PASSWORD는 승인된 비밀 관리 방식으로 공급
$env:MIG_META_TIBERO_OLD_ENGINE = 'TIBERO'
$env:MIG_META_TIBERO_OLD_SCHEMAS = 'SRC_SALES'
$env:MIG_META_TIBERO_OLD_URL = 'jdbc:tibero:thin:@localhost:8629:TESTTIBERO'
$env:MIG_META_TIBERO_OLD_USER = 'METADATA_READER'
# MIG_META_TIBERO_OLD_PASSWORD는 승인된 비밀 관리 방식으로 공급
java -jar .\mig-web\target\mig-web-0.4.0.jar
```

웹에 DB 접속 주소·비밀번호 입력창을 만들지 않았으며 SQLite/MD에 저장하지 않는다.
등록한 프로필·스키마만 수집 요청 가능하다. 반드시 실제 DB 권한 자체가 조회 전용인 계정을 사용한다.
코드는 ALL_TABLES, ALL_TAB_COLUMNS, ALL_TAB_COMMENTS, ALL_COL_COMMENTS, ALL_CONSTRAINTS, ALL_CONS_COLUMNS, ALL_INDEXES, ALL_IND_COLUMNS 고정 조회만 사용한다.
Oracle의 [ALL_TAB_COLUMNS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_TAB_COLUMNS.html)에는 길이·정밀도·기본값 등 사전 항목이 정의되어 있다.
Tibero 6.2/7.2의 세부 버전별 사전 컬럼·권한·LONG 기본값 처리와 JDBC 호환성은 실제 서버에서 검증해야 한다.
어떤 사전 쿼리라도 실패하면 스냅샷을 저장하지 않는다. 스키마 접근 범위와 정의가 동시에 바뀌지 않는 조건을 DBA가 확보한다.

웹이 원본 DB에 연결될 수 없다면 승인된 별도 ETL 호스트에서 **메타만** 추출하여 JSON을 웹에 등록할 수 있다.

```powershell
# mig-batch의 MIG_<PROFILE>_URL / USER / PASSWORD는 조회 전용 계정으로 설정
java -jar .\mig-batch\target\mig-batch-0.4.0.jar catalog-export ORACLE ORACLE_OLD LEGACY_SALES ./asis-oracle.json
java -jar .\mig-batch\target\mig-batch-0.4.0.jar catalog-export TIBERO TIBERO_OLD SRC_SALES ./asis-tibero.json
```

기존 파일 덮어쓰기 금지. 실제 데이터는 선택하지 않는다. 웹 등록 전 추출 출처·범위·버전·시점을 관리자와 DBA가 확인한다.
오프라인 JSON 등록은 파일의 스키마와 논리적 일관성을 검사하며 실제 DB에서 수집되었다는 서명 증명은 아니다.
사전 주석이나 기본값에 내부 업무 정보가 포함될 수 있으므로 실제 메타 JSON, DDL, MD 및 SQLite 파일을 공개 저장소에 커밋하지 않는다.

## 3. MD 매핑 등록/승인 검증

- AS-IS 프로필/스키마/테이블 존재, DB 종류와 정확한 JDBC 버전.
- 모든 원본 물리 컬럼의 이름/집합, 데이터타입, 길이 단위, NUMBER 정밀도/스케일, NULL.
- PK 순서/활성 상태, 정의한 인덱스 구성과 유일성, 정의한 CHECK 이름/활성 상태.
- 전체 컬럼 매핑/자동 복사/제외와 TO-BE 정의의 구조 유효성 및 검토용 DDL 생성 가능 여부.
- FK가 있는 원본은 현재 mig-batch의 지원 범위 외로 차단. 특수 타입과 FK/LOB 이관은 후속 확장 영역.
- 신규 등록·수정·검토 요청·승인 시 대조한다. 실패하면 개정본을 저장하지 않는다.
- 검토 요청 이후 메타 스냅샷 ID가 달라지면 승인 차단. 반려 후 최신 메타로 검증 및 재제출.
- 승인본과 메타 스냅샷을 함께 고정한다. 이후 카탈로그 갱신이 기존 승인 이력을 덮어쓰지 않는다. 승인 화면에 최신 메타와 다르면 경고 표시.
- 0.3.0 이전 승인본은 이력상 메타 검증 기록이 없음을 표시한다. 기존 승인 파일은 유지되며 새 검토 요청부터 메타가 필요하다.
- 파생 승인 MD/DDL에 AS-IS 기준 스냅샷 ID 및 테이블 해시가 포함된다. 실행용 서명 JSON은 원본 MD를 서명하는 기존 형식을 유지한다(카탈로그 자체 서명은 아님).
- 승인·카탈로그 검증은 실제 DB의 현재 값/DDL/운영 권한을 보증하지 않는다. 최종 배치 check와 DBA 검토는 별도로 필요하다.

## 4. TO-BE 생성 DDL

웹 > MD 설계서 / 승인 번들 > 승인된 개정본 > **TO-BE 생성 DDL 다운로드**.
원본 승인 문서 ID/개정/해시가 포함된 SQL 파일을 생성한다.
- `CREATE TABLE <SCHEMA>.<TABLE>` 및 모든 타입·NULL 정의
- PK (순서 고정)
- 이름이 지정된 CHECK
- 일반/UNIQUE 인덱스
- 컬럼 논리명은 검토용 SQL 주석

CHECK는 정의한 컬럼의 리터럴 비교, IN, BETWEEN, IS NULL/IS NOT NULL, AND/OR, 괄호 조합만 허용한다.
문자 리터럴은 안전한 따옴표 표현, 숫자는 대상 타입으로 검사한다. 함수·임의 표현식·서브쿼리·세미콜론으로 연결된 명령을 직접 삽입하지 않는다.
본문 SQL/DDL 초안은 실행하지 않으며 테이블스페이스, 스토리지, FK/UK 별도 제약, 권한, 물리 옵션, 트리거, 기본값 및 시퀀스 생성은 DBA 별도 검토.
DDL은 다운로드만 수행한다. 신규 대상 빈 테이블을 DBA가 별도 절차로 생성한다. 자동 DROP/ALTER/DB 실행 없음.

서명 승인본을 가진 별도 배치 호스트에서도 DB 연결 없이 생성 가능하다.

```powershell
java -jar .\mig-batch\target\mig-batch-0.4.0.jar ddl ./approved.json ./local-keys/web/approval-public.key ./target.sql
```

MD의 status를 임의로 APPROVED라고 적은 것만으로 실행·DDL 승인 권한이 생기지 않는다.

## 5. H2 합성 실습

개인 테스트 폴더에서만 웹 실행 전 다음을 설정한다.

```powershell
$env:MIGBOARD_CATALOG_ALLOW_LAB = 'true'
```

웹 관리자 > AS-IS 메타 관리 > `examples/catalog/` 내 JSON 3개 등록.
각 파일은 기존 가상 MD의 AS-IS 테이블 정의 예제이다. 실제 Oracle/Tibero에서 추출한 결과가 아니다.
그 다음 기존 예제 MD를 등록·검토·승인하고 DDL/승인 확정 MD를 내려받는다.
합성 메타는 source/target.version이 null인 실습 계약에만 사용 가능하다. 실제 운영에서는 실습 모드를 끈다.
MD/CLI 이관 실습은 [기본 가이드](MD_이관_배치_가이드.md) 참조.
