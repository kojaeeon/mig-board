# Mig Board 0.4.0 — 독립 웹 + ETL 배치

## 1. 구성과 책임 분리

| 모듈 | 역할 | 운영 DB 접속 |
|---|---|---|
| mig-common | YAML 스키마·규칙 검증, 전략, 서명, 검토 MD | 없음 |
| mig-web | Thymeleaf 설계·승인·이력·증적 검토, 기존 실습 | 신규 MD 경로에서는 없음 |
| mig-batch | Spring Batch 청크 기반 Reader→Processor→Writer, JDBC 메타 확인, 대사 | 별도 승인된 조회/적재 계정 |

기존 SQLite/Oracle Free 실습은 호환을 위해 웹에 남아 있다. 새 MD 승인 경로와 별개이며 기본 외부 DB 실행은 허용하지 않는다. 두 JAR은 별개 프로세스다. 웹은 원본·대상 운영 계정이나 암호를 전달하지 않는다.

```text
업무 담당자 .md → 구조검사 → 검토요청 → 관리자 승인
                              ↓ Ed25519 서명(고정 개정·해시)
                 mig-batch check → run → verify
                              ↓ 별도 Ed25519 서명 증적
                         웹 관리자 증적 등록
```

## 2. Java 21에서 빌드/실행

```powershell
mvn clean verify
java -jar mig-batch/target/mig-batch-0.4.0.jar --help
```

두 JAR: `mig-web/target/mig-web-0.4.0.jar`, `mig-batch/target/mig-batch-0.4.0.jar`.
승인된 사내 Maven 저장소를 사용해 의존성을 확보하고, 폐쇄망에서 동일 버전 JDK21/Maven으로 재빌드하거나 승인받은 빌드 JAR를 배포한다. 외부 CDN 없음. 사내 정책을 변경하지 않는다.

### 키 생성 (개발 PC 예시)

```powershell
java -jar mig-batch/target/mig-batch-0.4.0.jar keygen ./local-keys/web
java -jar mig-batch/target/mig-batch-0.4.0.jar keygen ./local-keys/batch
$env:MIGBOARD_APPROVAL_PRIVATE_KEY = './local-keys/web/approval-private.key'
$env:MIGBOARD_EVIDENCE_PUBLIC_KEY = './local-keys/batch/approval-public.key'
$env:MIGBOARD_DEMO_SEED = 'false'
java -jar mig-web/target/mig-web-0.4.0.jar
```

기존 웹 DB `data/mig-board.sqlite`를 유지한다. 실제 변경 전 서버를 정지하고 관리 DB와 WAL이 존재하면 함께 백업한다. 신규 테이블은 CREATE IF NOT EXISTS로 추가한다.
웹은 127.0.0.1:8080, 최초 business/admin 비밀번호는 콘솔 출력 또는 최초 환경변수 지정. 기존 계정은 유지한다.
웹 서명 private 키는 웹 계정만, batch 증적 private 키는 실행 계정만 읽도록 운영체제 권한 설정. 공개키는 승인된 경로로 교환. 키 파일, 실제 MD, 로컬 DB/증적을 GitHub에 올리지 않는다. 공개키 교체 시 이전 승인본 검증 키를 별도로 보존하는 정책 필요.

## 3. 웹 사용

0.4.0부터 AS-IS 기준 메타를 먼저 등록해야 MD 초안 등록/승인이 가능합니다.
[AS-IS 메타 및 TO-BE DDL 가이드](ASIS_메타_TOBE_DDL_가이드.md)를 확인하세요.
개인 H2 실습은 웹 시작 전 `$env:MIGBOARD_CATALOG_ALLOW_LAB = 'true'`를 설정하고 관리자 계정으로 `examples/catalog/`의 JSON을 등록합니다.
TO-BE는 아직 실제 테이블이 없어도 승인 가능하며 승인본의 DDL 다운로드를 제공하고 자동 실행하지 않습니다.


- 사이드바 **MD 설계서 / 승인 번들**. 업무 계정으로 examples 중 한 파일을 업로드한다.
- 두 장의 테이블 정의와 매핑 규칙 그리드로 검토한다. 초안·반려 상태에서는 그리드 규칙 편집 또는 MD 원문 수정 후 저장.
- 웹 서버 관리 DB의 승인 단계가 권한 기준이다. 파일 내 자체 status/approval 필드는 권한이 아니다.
- 관리자 계정은 업무 초안 제출본을 검토한다. 업무 담당자는 다른 담당자 문서를 볼 수 없다. 관리자만 모든 문서/서명 번들을 접근한다.
- 승인본은 수정하지 않는다. 새 개정이 필요하면 후속 초안 생성. 구 승인본의 다운로드는 개정 번호로 유지된다. 오래된 승인본을 오용하지 않도록 실제 이관 시 지정된 버전을 별도 승인한다.
- 승인 개정에서 **승인 확정 MD 다운로드**로 전체 테이블/매핑 규칙과 승인 메타데이터를 내보낼 수 있다. 자동 매핑은 명시 COPY로 펼쳐 기록한다. 파생 MD는 실행 승인본이 아니며, 실제 실행에는 아래 서명 JSON이 필요하다.
- 원본 MD 외 **자동 생성 검토 MD**는 프론트메터에서 재생성한다. 사용자 본문의 SQL/서술은 실행 대상이 아니며 원본 MD는 참고 문서다.
- 관리자 승인 후 해당 버전의 **서명 승인본 다운로드** (.json). 실제 웹 어플리케이션이 서명해야 하며 CLI 임의 원문 실행 금지.

## 4. 개인 PC의 합성 실습 (Tibero 라이선스 불필요)

새 폴더에 테스트 도구가 H2 Oracle 호환 모드 파일을 만든다. 이는 실제 Tibero/Oracle 서버 테스트가 아니다.

```powershell
java -jar mig-batch/target/mig-batch-0.4.0.jar lab-init ./local-lab/ot oracle-tibero
Get-Content ./local-lab/ot/lab-env.txt
```

출력에 표시된 환경 변수 할당 명령을 **PowerShell 콘솔에 직접 입력**한다 (스크립트 실행 정책 변경 불필요).
웹에서 examples/02_oracle_to_tibero_TB_SALES.md 승인 후 다운로드 파일명을 아래 경로에 놓는다. 3건, A/S/C→01/02/03 및 음수·NULL·한글·선행0 검증을 수행한다.

```powershell
$env:MIG_BATCH_EVIDENCE_PRIVATE_KEY = './local-keys/batch/approval-private.key'
$env:MIG_BATCH_CHUNK = '2'
java -jar mig-batch/target/mig-batch-0.4.0.jar check ./approved.json ./local-keys/web/approval-public.key ./local-lab/ot/work --lab
java -jar mig-batch/target/mig-batch-0.4.0.jar run ./approved.json ./local-keys/web/approval-public.key ./local-lab/ot/work --lab --confirm-frozen
java -jar mig-batch/target/mig-batch-0.4.0.jar verify ./approved.json ./local-keys/web/approval-public.key ./local-lab/ot/work --lab
```

Tibero→Tibero 동일 구조 실습은 다른 새 폴더와 `lab-init ./local-lab/tt tibero-tibero`, examples/01_tibero_to_tibero_SALES_HIST.md를 선택한다. 별도 승인본/작업 폴더를 사용한다.

## 5. 실제 DB 연결/사전 검증 (실제 운영 전 별도 승인 필요)

MD의 source/target.profile 값으로 환경 변수 이름을 정한다. 승인된 계정 사용. 원본은 DB 권한 자체가 SELECT 전용이어야 하며 대상은 사전 생성된 전용 빈 테이블과 최소 INSERT/SELECT 권한이어야 한다. 아래 값은 예시이며 실제 정보가 아니다.

```powershell
$env:MIG_ORACLE_OLD_URL = 'jdbc:oracle:thin:@//localhost:1521/TESTSERVICE'
$env:MIG_ORACLE_OLD_USER = 'SOURCE_READ_ONLY'
$env:MIG_TIBERO_NEW_URL = 'jdbc:tibero:thin:@localhost:8629:TESTTIBERO'
$env:MIG_TIBERO_NEW_USER = 'TARGET_LOADER'
# Password 환경 변수는 승인된 비밀 관리 방식으로 공급한다. URL/MD/명령 로그에 저장하지 않는다.
java -jar mig-batch/target/mig-batch-0.4.0.jar probe ORACLE ORACLE_OLD
java -jar mig-batch/target/mig-batch-0.4.0.jar probe TIBERO TIBERO_NEW
```

probe가 출력한 정확한 JDBC DB 버전 문자열을 MD의 source/target.version에 설정하고 검토·승인한다. 가상 예제 null 버전은 실제 실행에서 거부한다. 실제 계정 로그인, 드라이버, 메타 조회 권한, 데이터 사전 컬럼, NLS/문자셋 및 DATE/TIMESTAMP 동작을 실습 환경에서 먼저 검증한다. 대상에는 활성 트리거와 FK가 없어야 한다. 대상 CHECK 표현식, 참조 관계, 인덱스/권한/트리거 등 운영 DDL은 DBA가 별도로 검토해야 한다. DDL 자동 실행, 데이터 삭제/UPDATE, 덤프 직접 복원은 지원하지 않는다.

`check`는 읽기 전용 데이터 사전/전체 데이터 투영 검사, 대상 빈 상태 검사, 형식·필수값·코드·정밀도·길이·문자셋 왕복을 수행한다. 모든 작업은 반드시 승인된 테스트 DB부터 진행하며 `--lab`은 H2 로컬 파일에만 허용된다. 실제 DB에서는 --lab 없이 실행한다.

## 6. 실행과 재개 원칙

- 승인 번들의 서명, 정확한 개정 번호, SHA-256 확인. 변경된 MD나 잘못된 공개키는 차단.
- FULL / ALL_ROWS / ONE_TO_ONE / PK 기반. 대상 모든 컬럼에 하나의 규칙 필요. 원본 제외 컬럼은 이유와 업무 승인 필요.
- format 1.0의 기존 COPY/NUMBER CAST/CODE_MAP/PARAMETER는 그대로 지원. format 1.1에서 자동 매핑·다중 컬럼·문자열·수치·일자·업무 조건 확장. [컬럼 변환 규칙 가이드](컬럼_변환_규칙_가이드.md) 참조.
- VARCHAR2, NUMBER(p,s), DATE, TIMESTAMP(p) 지원. 복합 PK 가능(순서와 타입 동일). FK/JOIN/LOB/임의 SQL/증분/CDC/병렬 파티션은 별도 모듈 설계 대상.
- Spring Batch의 chunk 트랜잭션으로 적재. 각 청크에서 INSERT 후 값 왕복 비교. 최신 대상행을 임의로 덮어쓰거나 삭제하지 않는다.
- 완료 전 전체 재조회: 건수, PK 키 집합, 모든 매핑 결과 비교. 모든 숫자 값의 일치로 합계도 일치. 실패 시 완료 처리하지 않는다. 소스 데이터 자체가 아니라 변환 후 투영의 순서 고정 해시를 기록한다.
- 데이터 동결과 대상 독점 사용은 외부 운영 절차로 보장(앱/배치/외부 인터페이스 모두 정지). `--confirm-frozen`은 운영자가 이 전제 확인을 한 경우만 지정. 자동 동결/분산 락/대상 시스템 외부 트랜잭션 제어는 없음.
- 같은 작업 폴더의 파일 락, 서명 해시/원본·대상 프로필 지문 및 투영값 해시로 재시작 확인. 실패 이후 완료된 청크가 남을 수 있다. 상태가 RUNNING으로 남으면 정확한 동일 승인본·폴더·동결 원본으로 `run ... --confirm-frozen --resume` 실행. 전체 정렬 스캔부터 반복하되 이미 일치하는 대상행은 건너뛰고 나머지만 INSERT한다. 기존행 불일치나 추가 대상행은 중단.
- Spring Batch 실행 메타는 작업 폴더 H2 `batch-meta.mv.db`, 상태는 `*.state.json`. 전송/백업/재시작 시 작업 폴더 전체를 보호한다. 로컬 락은 단일 작업 폴더에만 유효하다. 동일 대상에 여러 호스트/폴더로 병렬 실행하지 않는다.
- 로그는 데이터/암호/실DB URL을 출력하지 않는다. `report-*.json` (로컬 요약) 및 선택적으로 `evidence-*.json` (서명된 요약)을 기록한다.
- 증적 서명 키를 사용한 경우 웹의 승인본 상세에서 서명 증적 등록. 문서/개정/해시와 공개키가 일치하며 중복 attempt는 거부. H2 실습 증적은 화면에 명시적으로 표시된다. 서명은 출처·무결성을 증명할 뿐 승인된 실제 DB 접속 및 업무 검수 자체를 보증하지 않는다.

## 7. 운영 적용 전 필수 검증 / 미지원

이 제품형 0.4.0은 실서버 전환의 완성품 인증이 아니다. 사내 승인 후 실제 Oracle/Tibero 정확한 버전에서 DB별 JDBC 메타, BYTE/CHAR, 한글, LOB/특수 타입, timezone, 체크/인덱스/DDLs, 데이터량·메모리·처리시간, 디스크 용량, 타깃 독점, 백업/롤백/장애 리허설을 별도 수행한다. 현재 한 승인 MD는 한 테이블이며, 승인본 세트는 수동 순서로 묶는다. 자동 의존 순서 산정 및 프로젝트 조직 권한/중앙 DB/HTTPS/감사 보존·키 회전은 후속 운영 요건이다. 대용량 단순 동일구조 이관은 vendor tbExport/tbImport 및 T-UP 적합성을 우선 비교한다. 신규 엔진의 DB 왕복 대사 비용을 실제 데이터량에서 계측해야 한다.

## 8. 여러 테이블을 하나의 확정 세트로 묶기

관리자 → MD 설계서 → **승인본 이관 세트**에서 승인된 문서의 정확한 개정본을 순서대로 추가한다(최대 50개). 목록을 위에서 아래 순서로 편집하고 새 세트를 저장한다. 세트는 변경하지 않고 수정이 필요하면 새 세트를 생성한다. 서명된 cutover JSON은 순서·ID·개정·문서 해시를 하나로 서명한다. 동일 문서 중복과 같은 프로필/대상 테이블 중복은 금지한다.

```powershell
java -jar mig-batch/target/mig-batch-0.4.0.jar check-set ./cutover.json ./local-keys/web/approval-public.key ./cutover-work --lab
java -jar mig-batch/target/mig-batch-0.4.0.jar run-set ./cutover.json ./local-keys/web/approval-public.key ./cutover-work --lab --confirm-frozen
java -jar mig-batch/target/mig-batch-0.4.0.jar verify-set ./cutover.json ./local-keys/web/approval-public.key ./cutover-work --lab
```

실행 전 전체 멤버 사전 검사, 각 멤버의 투영 해시/건수/프로필 고정 후 순차 실행, 마지막 전체 재대사를 수행한다. 멤버별 폴더에서 승인본 증적을 조회하거나 웹에 등록할 수 있다. 실패 시 동일 세트·폴더로 run-set ... --resume; 완료 테이블은 다시 쓰지 않고 대사하고 실패 테이블은 재개, 미시작 테이블도 초기 동결 기준과 일치해야 실행 가능하다. 테이블 간 원자적 롤백은 제공하지 않는다. 실제 FK 의존 그래프 자동 분석 및 복잡한 다중 테이블 변환은 지원하지 않으므로 운용 순서와 종속성은 DBA가 별도 검토한다.
