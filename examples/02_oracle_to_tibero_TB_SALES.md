---
format_version: "1.0"
status: DRAFT
revision: 1
sample_data: true
approval:
  state: DRAFT
  approved_by: null
  approved_at: null

id: MIG-OT-001
track: ORACLE_TIBERO
title: 영업정보 이관
owner_role: 영업업무
source:
  profile: ORACLE_OLD
  engine: ORACLE
  version: null
  schema: LEGACY_SALES
  table: SALES
  comment: 기존 영업정보
  columns:
    - {name: SALE_ID, type: "VARCHAR2(12)", length_unit: BYTE, nullable: false, comment: 영업번호}
    - {name: SALE_DT, type: DATE, nullable: false, comment: 영업일시}
    - {name: SALE_AMT, type: "NUMBER(15,2)", nullable: false, comment: 영업금액}
    - {name: ST_CD, type: "VARCHAR2(1)", length_unit: BYTE, nullable: true, comment: 기존 상태코드}
    - {name: MEMO, type: "VARCHAR2(200)", length_unit: BYTE, nullable: true, comment: 비고}
    - {name: OLD_FLAG, type: "VARCHAR2(1)", length_unit: BYTE, nullable: true, comment: 폐기예정 플래그}
  primary_key: [SALE_ID]
  foreign_keys: []
  indexes:
    - {name: IX_SALES_DT, columns: [SALE_DT], unique: false}
target:
  profile: TIBERO_NEW
  engine: TIBERO
  version: null
  schema: NEW_SALES
  table: TB_SALES
  comment: 신규 영업정보
  columns:
    - {name: SALES_NO, type: "VARCHAR2(12)", length_unit: BYTE, nullable: false, comment: 영업번호}
    - {name: SALES_DTM, type: DATE, nullable: false, comment: 영업일시}
    - {name: AMOUNT, type: "NUMBER(18,2)", nullable: false, comment: 영업금액}
    - {name: STATUS_CD, type: "VARCHAR2(2)", length_unit: BYTE, nullable: false, comment: 신규 상태코드}
    - {name: REMARK, type: "VARCHAR2(400)", length_unit: BYTE, nullable: true, comment: 비고}
    - {name: MIG_TS, type: "TIMESTAMP(6)", nullable: false, comment: 이관 기준시각}
  primary_key: [SALES_NO]
  foreign_keys: []
  checks:
    - {name: CK_TB_SALES_STATUS, expression: "STATUS_CD IN ('01','02','03')"}
  indexes:
    - {name: IX_TB_SALES_DTM, columns: [SALES_DTM], unique: false}
mapping:
  cardinality: ONE_TO_ONE
  selection: ALL_ROWS
  key_pairs:
    - {source: SALE_ID, target: SALES_NO}
  rules:
    - {id: R01, source: SALE_ID, target: SALES_NO, op: COPY, null_policy: REJECT, note: 선행 0 유지}
    - {id: R02, source: SALE_DT, target: SALES_DTM, op: COPY, null_policy: REJECT, note: 시분초 포함}
    - id: R03
      source: SALE_AMT
      target: AMOUNT
      op: CAST
      target_type: "NUMBER(18,2)"
      overflow_policy: REJECT
      rounding_policy: REJECT_IF_PRECISION_LOSS
      null_policy: REJECT
      note: 금액 정밀도 확대, 값 변경 금지
    - id: R04
      source: ST_CD
      target: STATUS_CD
      op: CODE_MAP
      values:
        "A": "01"
        "S": "02"
        "C": "03"
      unmapped_policy: REJECT
      null_policy: REJECT
      note: 업무 담당자의 승인된 코드 정의 필요
    - {id: R05, source: MEMO, target: REMARK, op: COPY, null_policy: PRESERVE, overflow_policy: REJECT, note: 대상 문자셋 기준 길이 검사}
    - id: R06
      source: null
      target: MIG_TS
      op: PARAMETER
      parameter: cutover_ts
      null_policy: REJECT
      note: 실행마다 달라지는 현재 시각 대신 고정된 기준시각 사용
  unmapped_source:
    - {source: OLD_FLAG, disposition: EXCLUDE, reason: 신규 업무에서 미사용 예정, approval_required: true}
migration:
  mode: FULL
  strategy: T_UP_ANALYZE_THEN_APPROVED_ETL
  source_freeze: REQUIRED
  target_policy: EMPTY_TARGET
  reject_policy: BLOCK_CUTOVER
  parameters:
    cutover_ts: {type: "TIMESTAMP(6)", required: true, value: "2027-01-18 00:00:00.000000", note: 가상 시각, 실제 이관일 아님}
validation:
  - {id: V01, check: ROW_COUNT_EQUAL, severity: BLOCK}
  - {id: V02, check: PK_SET_EQUAL, severity: BLOCK}
  - {id: V03, check: SUM_EQUAL, source: SALE_AMT, target: AMOUNT, tolerance: "0.00", severity: BLOCK}
  - {id: V04, check: ROW_COMPARE_BY_KEY, rules: [R01, R02, R03, R04, R05, R06], severity: BLOCK}
  - {id: V05, check: CODE_MAP_MATCH, rule: R04, severity: BLOCK}
  - {id: V06, check: TARGET_LENGTH_FIT, rule: R05, severity: BLOCK}
  - {id: V07, check: SCHEMA_CONTRACT_MATCH, severity: BLOCK}
  - {id: V08, check: REJECT_COUNT_ZERO, severity: BLOCK}
---

# 오라클 → 티베로: 영업 테이블 구조·코드 변환

> 가상 데이터 기반 초안. 실제 DB 연결·SQL 실행·업무 승인 없음. 프론트메터가 구조화된 설계 원본이며 아래 표는 그 내용을 읽기 좋게 렌더링한 예다. 승인 상태는 파일 자체가 아니라 Mig Board의 서버 기록에서 확인해야 한다.

## 1. 테이블 정의서

### AS-IS — LEGACY_SALES.SALES
| 순번 | 물리명 | 논리명 | 타입 | 길이 기준 | PK | NULL 허용 | DEFAULT |
|---:|---|---|---|---|---|---|---|
| 1 | SALE_ID | 영업번호 | VARCHAR2(12) | BYTE | Y | N | - |
| 2 | SALE_DT | 영업일시 | DATE | - | - | N | - |
| 3 | SALE_AMT | 영업금액 | NUMBER(15,2) | - | - | N | - |
| 4 | ST_CD | 기존 상태코드 | VARCHAR2(1) | BYTE | - | Y | - |
| 5 | MEMO | 비고 | VARCHAR2(200) | BYTE | - | Y | - |
| 6 | OLD_FLAG | 폐기예정 플래그 | VARCHAR2(1) | BYTE | - | Y | - |

- PK: SALE_ID
- FK: 없음 (이 예시의 가정)
- 인덱스: IX_SALES_DT(SALE_DT)

### TO-BE — NEW_SALES.TB_SALES
| 순번 | 물리명 | 논리명 | 타입 | 길이 기준 | PK | NULL 허용 | DEFAULT |
|---:|---|---|---|---|---|---|---|
| 1 | SALES_NO | 영업번호 | VARCHAR2(12) | BYTE | Y | N | - |
| 2 | SALES_DTM | 영업일시 | DATE | - | - | N | - |
| 3 | AMOUNT | 영업금액 | NUMBER(18,2) | - | - | N | - |
| 4 | STATUS_CD | 신규 상태코드 | VARCHAR2(2) | BYTE | - | N | - |
| 5 | REMARK | 비고 | VARCHAR2(400) | BYTE | - | Y | - |
| 6 | MIG_TS | 이관 기준시각 | TIMESTAMP(6) | - | - | N | - |

- PK: SALES_NO
- FK: 없음 (이 예시의 가정)
- 인덱스: IX_TB_SALES_DTM(SALES_DTM)
- CHECK: CK_TB_SALES_STATUS STATUS_CD IN ('01','02','03')

## 2. AS-IS → TO-BE 컬럼 매핑

| 규칙 ID | AS-IS | TO-BE | 방식 | 조건·변환값 | NULL 처리 | 업무 설명 |
|---|---|---|---|---|---|---|
| R01 | SALE_ID | SALES_NO | COPY | 원본값 유지 | REJECT | 선행 0 유지 |
| R02 | SALE_DT | SALES_DTM | COPY | 원본값 유지 | REJECT | 시분초 포함 |
| R03 | SALE_AMT | AMOUNT | CAST | NUMBER(18,2) | REJECT | 금액 정밀도 확대, 값 변경 금지 |
| R04 | ST_CD | STATUS_CD | CODE_MAP | A→01, S→02, C→03 | REJECT | 업무 담당자의 승인된 코드 정의 필요 |
| R05 | MEMO | REMARK | COPY | 원본값 유지 | PRESERVE | 대상 문자셋 기준 길이 검사 |
| R06 | - | MIG_TS | PARAMETER | cutover_ts | REJECT | 실행마다 달라지는 현재 시각 대신 고정된 기준시각 사용 |

- 이관 제외 후보: OLD_FLAG (신규 업무에서 미사용 예정, 업무 승인 필요)

## 3. 이관 절차 및 검토

- 가상 사례: Oracle의 LEGACY_SALES.SALES를 Tibero NEW_SALES.TB_SALES로 이동하면서 물리명·금액 타입·상태코드를 변경한다.
- T-UP 등으로 Oracle 객체의 호환성을 분석한 뒤, 값 변환은 업무 규칙을 반영할 수 있는 승인된 ETL 도구 또는 검토된 Java/JDBC 구현으로 수행한다. Oracle .dmp를 tbImport로 직접 넣을 수 있다고 가정하지 않는다.
- A=정상, S=중지, C=해지라는 업무 의미는 이 예제에서만 사용하는 가정이다. 실제 업무 규칙과 OLD_FLAG 제외는 반드시 업무 담당자가 확인한다.
- 애플리케이션·배치의 쓰기를 중지하고 동일 기준점으로 추출한다. 미매핑, 필수값 NULL, 길이 초과 등은 오류로 분리하여 전환 승인을 차단한다. 오류를 조용히 누락하지 않는다.
- cutover_ts는 한 실행 세트에서 확정하고 재실행 때도 같은 값을 사용한다. 예시 날짜는 실제 일정이 아니다. 시간대 기준도 업무와 합의한다.

### 대상 DDL 초안 (검토용)

```sql
CREATE TABLE NEW_SALES.TB_SALES (
  SALES_NO   VARCHAR2(12 BYTE) NOT NULL,
  SALES_DTM  DATE NOT NULL,
  AMOUNT     NUMBER(18,2) NOT NULL,
  STATUS_CD  VARCHAR2(2 BYTE) NOT NULL,
  REMARK     VARCHAR2(400 BYTE),
  MIG_TS     TIMESTAMP(6) NOT NULL,
  CONSTRAINT PK_TB_SALES PRIMARY KEY (SALES_NO),
  CONSTRAINT CK_TB_SALES_STATUS CHECK (STATUS_CD IN ('01','02','03'))
);
CREATE INDEX NEW_SALES.IX_TB_SALES_DTM
  ON NEW_SALES.TB_SALES (SALES_DTM);
```

대상 DB의 실제 문법·문자셋·제약조건·인덱스·권한 검토 후 별도 승인한다. DDL과 아래 SQL은 설계 참고용이며 자동 실행하지 않는다.

## 4. 가상 데이터 검증 예

| SALE_ID | SALE_AMT | ST_CD | SALES_NO | AMOUNT | STATUS_CD | 결과 |
|---|---:|---|---|---:|---|---|
| 000000000001 | 100.25 | A | 000000000001 | 100.25 | 01 | 정상 |
| 000000000002 | 200.75 | S | 000000000002 | 200.75 | 02 | 정상 |
| 000000000003 | 30.00 | X | - | - | - | 미정의 코드 오류 |

첫 두 행만 적재하면 원본 3건 / 대상 2건 / 오류 1건으로 전환 검증은 실패한다. X 처리 규칙을 업무에서 확정한 다음 승인된 새 개정본으로 재검증한다. 임의로 X를 01로 바꾸거나 제외하지 않는다.

### 원본 사전 점검 (Oracle, 읽기 전용)

```sql
SELECT ST_CD, COUNT(*) AS CNT
FROM LEGACY_SALES.SALES
GROUP BY ST_CD;

SELECT COUNT(*) AS UNMAPPED_COUNT
FROM LEGACY_SALES.SALES
WHERE ST_CD IS NULL OR ST_CD NOT IN ('A','S','C');
```

### 집계 확인 (두 DB에서 각각 읽기 전용)

```sql
-- Oracle
SELECT COUNT(*) AS CNT, COUNT(DISTINCT SALE_ID) AS KEY_CNT,
       SUM(SALE_AMT) AS TOTAL_AMT
FROM LEGACY_SALES.SALES;

-- Tibero
SELECT COUNT(*) AS CNT, COUNT(DISTINCT SALES_NO) AS KEY_CNT,
       SUM(AMOUNT) AS TOTAL_AMT
FROM NEW_SALES.TB_SALES;
```

### 매핑 반영 후 키 단위 대사 예 (검증용 예상값)

```sql
-- Oracle에서 예상 TO-BE 값을 조회한다.
-- 미정의 코드가 있는 경우 사전 검증 실패로 처리한다.
SELECT SALE_ID AS SALES_NO,
       SALE_DT AS SALES_DTM,
       CAST(SALE_AMT AS NUMBER(18,2)) AS AMOUNT,
       CASE ST_CD
         WHEN 'A' THEN '01'
         WHEN 'S' THEN '02'
         WHEN 'C' THEN '03'
       END AS STATUS_CD,
       MEMO AS REMARK
FROM LEGACY_SALES.SALES
ORDER BY SALE_ID;

-- Tibero 실제값을 별도로 조회한다.
SELECT SALES_NO, SALES_DTM, AMOUNT, STATUS_CD, REMARK
FROM NEW_SALES.TB_SALES
ORDER BY SALES_NO;
```

두 결과를 SALES_NO 기준으로 비교한다. MIG_TS는 별도로 실제 승인된 cutover_ts와 비교한다. 대상 문자셋의 바이트 길이는 적재 전 검사하고, 문자열을 잘라내는 자동 처리는 금지한다. 합계만 일치하는 것으로 승인하지 않는다.

참고: [Tibero 전환 도구 비교](https://support.tibero.com/hc/ko/articles/14198970887823-Tibero-%EC%A0%84%ED%99%98-%EB%B0%A9%EB%B2%95), [Oracle 데이터 타입](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Data-Types.html)

## 5. 검증 결과 기록 양식

| 검증 ID | 기준 | 판정 | 증적/비고 |
|---|---|---|---|
| V01 | ROW_COUNT_EQUAL | 미수행 | - |
| V02 | PK_SET_EQUAL | 미수행 | - |
| V03 | SUM_EQUAL | 미수행 | - |
| V04 | ROW_COMPARE_BY_KEY | 미수행 | - |
| V05 | CODE_MAP_MATCH | 미수행 | - |
| V06 | TARGET_LENGTH_FIT | 미수행 | - |
| V07 | SCHEMA_CONTRACT_MATCH | 미수행 | - |
| V08 | REJECT_COUNT_ZERO | 미수행 | - |

## 6. 변경·승인 이력

| 개정 | 상태 | 작성/승인 | 비고 |
|---|---|---|---|
| 1 | DRAFT | 미지정 | 예제 초안 |

서버의 검토/승인 이력과 문서 해시를 기준으로 개정본을 고정한다. 본문의 표는 프론트메터로부터 재생성하고 수동 변경으로 구조화 데이터와 불일치하지 않게 한다. format 1.0 프론트메터는 Mig Board 0.3.0에서 하위 호환되며 서명·사전 검증을 통과한 승인본으로 실행한다. 원본 문서의 SQL은 참고용이다.
