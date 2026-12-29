---
format_version: "1.0"
status: DRAFT
revision: 1
sample_data: true
approval:
  state: DRAFT
  approved_by: null
  approved_at: null

id: MIG-TT-001
track: TIBERO_UPGRADE
title: 영업이력 이관
owner_role: 영업업무
source:
  profile: TIBERO_OLD
  engine: TIBERO
  version: null
  schema: SRC_SALES
  table: SALES_HIST
  comment: 영업이력
  columns:
    - {name: SALE_ID, type: "VARCHAR2(12)", length_unit: BYTE, nullable: false, comment: 영업번호}
    - {name: SALE_DT, type: DATE, nullable: false, comment: 영업일시}
    - {name: SALE_AMT, type: "NUMBER(18,2)", nullable: false, comment: 영업금액}
    - {name: ST_CD, type: "VARCHAR2(1)", length_unit: BYTE, nullable: false, comment: 상태코드}
    - {name: MEMO, type: "VARCHAR2(200)", length_unit: BYTE, nullable: true, comment: 비고}
    - {name: UPD_TS, type: "TIMESTAMP(6)", nullable: true, comment: 최종변경시각}
  primary_key: [SALE_ID]
  foreign_keys: []
  indexes:
    - {name: IX_SALES_HIST_DT, columns: [SALE_DT], unique: false}
target:
  profile: TIBERO_NEW
  engine: TIBERO
  version: null
  schema: TGT_SALES
  table: SALES_HIST
  comment: 영업이력
  columns:
    - {name: SALE_ID, type: "VARCHAR2(12)", length_unit: BYTE, nullable: false, comment: 영업번호}
    - {name: SALE_DT, type: DATE, nullable: false, comment: 영업일시}
    - {name: SALE_AMT, type: "NUMBER(18,2)", nullable: false, comment: 영업금액}
    - {name: ST_CD, type: "VARCHAR2(1)", length_unit: BYTE, nullable: false, comment: 상태코드}
    - {name: MEMO, type: "VARCHAR2(200)", length_unit: BYTE, nullable: true, comment: 비고}
    - {name: UPD_TS, type: "TIMESTAMP(6)", nullable: true, comment: 최종변경시각}
  primary_key: [SALE_ID]
  foreign_keys: []
  indexes:
    - {name: IX_SALES_HIST_DT, columns: [SALE_DT], unique: false}
mapping:
  cardinality: ONE_TO_ONE
  selection: ALL_ROWS
  key_pairs:
    - {source: SALE_ID, target: SALE_ID}
  rules:
    - {id: R01, source: SALE_ID, target: SALE_ID, op: COPY, null_policy: REJECT, note: 선행 0과 문자 원형 유지}
    - {id: R02, source: SALE_DT, target: SALE_DT, op: COPY, null_policy: REJECT, note: 시분초 포함}
    - {id: R03, source: SALE_AMT, target: SALE_AMT, op: COPY, null_policy: REJECT, note: 소수점 2자리 유지}
    - {id: R04, source: ST_CD, target: ST_CD, op: COPY, null_policy: REJECT, note: 코드 변경 없음}
    - {id: R05, source: MEMO, target: MEMO, op: COPY, null_policy: PRESERVE, note: 한글과 NULL 유지}
    - {id: R06, source: UPD_TS, target: UPD_TS, op: COPY, null_policy: PRESERVE, note: 소수초 6자리 유지}
  unmapped_source: []
migration:
  mode: FULL
  strategy: TBEXPORT_TBIMPORT_CANDIDATE
  source_freeze: REQUIRED
  target_policy: EMPTY_TARGET
  reject_policy: BLOCK_CUTOVER
  parameters: {}
validation:
  - {id: V01, check: ROW_COUNT_EQUAL, severity: BLOCK}
  - {id: V02, check: PK_SET_EQUAL, severity: BLOCK}
  - {id: V03, check: SUM_EQUAL, source: SALE_AMT, target: SALE_AMT, tolerance: "0.00", severity: BLOCK}
  - {id: V04, check: ROW_COMPARE_BY_KEY, rules: [R01, R02, R03, R04, R05, R06], severity: BLOCK}
  - {id: V05, check: SCHEMA_CONTRACT_MATCH, severity: BLOCK}
  - {id: V06, check: REJECT_COUNT_ZERO, severity: BLOCK}
---

# 티베로 → 티베로: 영업이력 동일 구조 이관

> 가상 데이터 기반 초안. 실제 DB 연결·SQL 실행·업무 승인 없음. 프론트메터가 구조화된 설계 원본이며 아래 표는 그 내용을 읽기 좋게 렌더링한 예다. 승인 상태는 파일 자체가 아니라 Mig Board의 서버 기록에서 확인해야 한다.

## 1. 테이블 정의서

### AS-IS — SRC_SALES.SALES_HIST
| 순번 | 물리명 | 논리명 | 타입 | 길이 기준 | PK | NULL 허용 | DEFAULT |
|---:|---|---|---|---|---|---|---|
| 1 | SALE_ID | 영업번호 | VARCHAR2(12) | BYTE | Y | N | - |
| 2 | SALE_DT | 영업일시 | DATE | - | - | N | - |
| 3 | SALE_AMT | 영업금액 | NUMBER(18,2) | - | - | N | - |
| 4 | ST_CD | 상태코드 | VARCHAR2(1) | BYTE | - | N | - |
| 5 | MEMO | 비고 | VARCHAR2(200) | BYTE | - | Y | - |
| 6 | UPD_TS | 최종변경시각 | TIMESTAMP(6) | - | - | Y | - |

- PK: SALE_ID
- FK: 없음 (이 예시의 가정)
- 인덱스: IX_SALES_HIST_DT(SALE_DT)

### TO-BE — TGT_SALES.SALES_HIST
| 순번 | 물리명 | 논리명 | 타입 | 길이 기준 | PK | NULL 허용 | DEFAULT |
|---:|---|---|---|---|---|---|---|
| 1 | SALE_ID | 영업번호 | VARCHAR2(12) | BYTE | Y | N | - |
| 2 | SALE_DT | 영업일시 | DATE | - | - | N | - |
| 3 | SALE_AMT | 영업금액 | NUMBER(18,2) | - | - | N | - |
| 4 | ST_CD | 상태코드 | VARCHAR2(1) | BYTE | - | N | - |
| 5 | MEMO | 비고 | VARCHAR2(200) | BYTE | - | Y | - |
| 6 | UPD_TS | 최종변경시각 | TIMESTAMP(6) | - | - | Y | - |

- PK: SALE_ID
- FK: 없음 (이 예시의 가정)
- 인덱스: IX_SALES_HIST_DT(SALE_DT)

## 2. AS-IS → TO-BE 컬럼 매핑

| 규칙 ID | AS-IS | TO-BE | 방식 | 조건·변환값 | NULL 처리 | 업무 설명 |
|---|---|---|---|---|---|---|
| R01 | SALE_ID | SALE_ID | COPY | 원본값 유지 | REJECT | 선행 0과 문자 원형 유지 |
| R02 | SALE_DT | SALE_DT | COPY | 원본값 유지 | REJECT | 시분초 포함 |
| R03 | SALE_AMT | SALE_AMT | COPY | 원본값 유지 | REJECT | 소수점 2자리 유지 |
| R04 | ST_CD | ST_CD | COPY | 원본값 유지 | REJECT | 코드 변경 없음 |
| R05 | MEMO | MEMO | COPY | 원본값 유지 | PRESERVE | 한글과 NULL 유지 |
| R06 | UPD_TS | UPD_TS | COPY | 원본값 유지 | PRESERVE | 소수초 6자리 유지 |

## 3. 이관 절차 및 검토

- 가상의 구버전/신버전 티베로 환경이다. 실제 버전과 패치는 확인 전이라 null로 둔다.
- 동일 테이블·동일 컬럼 구조를 예로 하며 값 변환은 없다. 버전 차이로 인한 타입, 문자셋, 객체 호환성은 별도 점검한다.
- 애플리케이션, 배치, 인터페이스의 쓰기를 중지하고 일관된 원본 기준점을 확보한다. 덤프 추출 때 원본 DB는 기동 상태여야 한다.
- 실제 버전의 호환성을 확인한 뒤 tbExport/tbImport 또는 승인된 다른 이관 방식으로 시험한다. 전체 DB 덤프를 사용하는 경우 제어파일·테이블스페이스·계정·권한 등 별도 준비 범위를 확인한다.
- 대상은 비어 있는 새 테스트 테이블을 전제로 한다. 기존 대상 데이터의 삭제/덮어쓰기는 이 명세가 승인하지 않는다.

### 대상 DDL 초안 (검토용)

```sql
CREATE TABLE TGT_SALES.SALES_HIST (
  SALE_ID   VARCHAR2(12 BYTE) NOT NULL,
  SALE_DT   DATE NOT NULL,
  SALE_AMT  NUMBER(18,2) NOT NULL,
  ST_CD     VARCHAR2(1 BYTE) NOT NULL,
  MEMO      VARCHAR2(200 BYTE),
  UPD_TS    TIMESTAMP(6),
  CONSTRAINT PK_SALES_HIST PRIMARY KEY (SALE_ID)
);
CREATE INDEX TGT_SALES.IX_SALES_HIST_DT
  ON TGT_SALES.SALES_HIST (SALE_DT);
```

대상 DB의 실제 문법, 문자 길이 의미, 스키마·인덱스와 제약조건 이름을 검토한다. DDL은 실행 명령이 아니다.

## 4. 가상 데이터 검증 예

| 영업번호 | 영업금액 | 원본 상태 | 대상 예상 상태 |
|---|---:|---|---|
| 000000000001 | 100.25 | A | A |
| 000000000002 | 200.75 | S | S |

예상 건수 2, 금액 합계 301.00. 영업번호의 선행 0, 날짜의 시분초, 타임스탬프의 소수초, NULL 및 한글 비고가 보존되어야 한다.

### 집계 확인 (각 DB에서 별도 실행, 읽기 전용)

```sql
-- AS-IS
SELECT COUNT(*) AS CNT, COUNT(DISTINCT SALE_ID) AS KEY_CNT,
       SUM(SALE_AMT) AS TOTAL_AMT
FROM SRC_SALES.SALES_HIST;

-- TO-BE
SELECT COUNT(*) AS CNT, COUNT(DISTINCT SALE_ID) AS KEY_CNT,
       SUM(SALE_AMT) AS TOTAL_AMT
FROM TGT_SALES.SALES_HIST;
```

### 키 단위 검증

양쪽 DB에서 동일한 컬럼 순서로 추출하여 DA/ETL 검증 도구에서 SALE_ID로 비교한다. 서로 다른 DB 간 DB Link를 가정하지 않는다. 문자열은 문자 원형, 숫자는 Decimal, 날짜는 타입 값으로 비교하고 NULL과 빈 값의 처리 정책을 고정한다. 합계가 같아도 개별 영업금액이 다르면 실패로 기록한다.

```sql
-- AS-IS: 원본 DB에서
SELECT SALE_ID, SALE_DT, SALE_AMT, ST_CD, MEMO, UPD_TS
FROM SRC_SALES.SALES_HIST
ORDER BY SALE_ID;

-- TO-BE: 대상 DB에서
SELECT SALE_ID, SALE_DT, SALE_AMT, ST_CD, MEMO, UPD_TS
FROM TGT_SALES.SALES_HIST
ORDER BY SALE_ID;
```

참고: [Tibero 업그레이드 원본 DB 작업](https://docs.tibero.com/technical-guides/getting-started/upgrade/source-db-operations)

## 5. 검증 결과 기록 양식

| 검증 ID | 기준 | 판정 | 증적/비고 |
|---|---|---|---|
| V01 | ROW_COUNT_EQUAL | 미수행 | - |
| V02 | PK_SET_EQUAL | 미수행 | - |
| V03 | SUM_EQUAL | 미수행 | - |
| V04 | ROW_COMPARE_BY_KEY | 미수행 | - |
| V05 | SCHEMA_CONTRACT_MATCH | 미수행 | - |
| V06 | REJECT_COUNT_ZERO | 미수행 | - |

## 6. 변경·승인 이력

| 개정 | 상태 | 작성/승인 | 비고 |
|---|---|---|---|
| 1 | DRAFT | 미지정 | 예제 초안 |

서버의 검토/승인 이력과 문서 해시를 기준으로 개정본을 고정한다. 본문의 표는 프론트메터로부터 재생성하고 수동 변경으로 구조화 데이터와 불일치하지 않게 한다. format 1.0 프론트메터는 Mig Board 0.3.0에서 하위 호환되며 서명·사전 검증을 통과한 승인본으로 실행한다. 원본 문서의 SQL은 참고용이다.
