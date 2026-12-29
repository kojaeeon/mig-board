---
format_version: "1.1"
id: MIG-OT-003
title: 영업 연락처·금액 변환
track: ORACLE_TIBERO
source:
  profile: ORACLE_CONTACT
  engine: ORACLE
  version: null
  schema: LEGACY_SALES
  table: CONTACTS
  columns:
    - {name: SALE_ID, type: "VARCHAR2(12)", length_unit: BYTE, nullable: false}
    - {name: SALE_DT, type: DATE, nullable: false}
    - {name: TEL_AREA, type: "VARCHAR2(3)", length_unit: BYTE, nullable: false}
    - {name: TEL_LOCAL, type: "VARCHAR2(9)", length_unit: BYTE, nullable: false}
    - {name: BRANCH_PATH, type: "VARCHAR2(20)", length_unit: BYTE, nullable: false}
    - {name: NET_AMT, type: "NUMBER(15,2)", nullable: false}
    - {name: TAX_AMT, type: "NUMBER(15,2)", nullable: false}
    - {name: ST_CD, type: "VARCHAR2(1)", length_unit: BYTE, nullable: false}
    - {name: MEMO, type: "VARCHAR2(400)", length_unit: BYTE, nullable: true}
    - {name: OLD_FLAG, type: "VARCHAR2(1)", length_unit: BYTE, nullable: true}
  primary_key: [SALE_ID]
  foreign_keys: []
  indexes: []
target:
  profile: TIBERO_CONTACT
  engine: TIBERO
  version: null
  schema: NEW_SALES
  table: TB_CONTACTS
  columns:
    - {name: SALE_ID, type: "VARCHAR2(12)", length_unit: BYTE, nullable: false}
    - {name: SALE_DT, type: DATE, nullable: false}
    - {name: PHONE_NO, type: "VARCHAR2(20)", length_unit: BYTE, nullable: false}
    - {name: REGION, type: "VARCHAR2(10)", length_unit: BYTE, nullable: false}
    - {name: BRANCH_NO, type: "VARCHAR2(10)", length_unit: BYTE, nullable: false}
    - {name: GROSS_AMT, type: "NUMBER(18,2)", nullable: false}
    - {name: STATUS_CD, type: "VARCHAR2(2)", length_unit: BYTE, nullable: false}
    - {name: MEMO, type: "VARCHAR2(400)", length_unit: BYTE, nullable: true}
    - {name: USE_YN, type: "VARCHAR2(1)", length_unit: BYTE, nullable: false}
  primary_key: [SALE_ID]
  foreign_keys: []
  indexes: []
mapping:
  cardinality: ONE_TO_ONE
  selection: ALL_ROWS
  default: AUTO_COPY
  key_pairs: [{source: SALE_ID, target: SALE_ID}]
  lookups:
    status_codes: {"A": "01", "S": "02", "C": "03"}
  rules:
    - id: R01
      sources: [TEL_AREA, TEL_LOCAL]
      targets: [PHONE_NO]
      op: CONCAT
      separator: "-"
      null_policy: REJECT
    - id: R02
      source: BRANCH_PATH
      targets: [REGION, BRANCH_NO]
      op: SPLIT
      separator: "/"
      expected_parts: 2
      error_policy: REJECT
      null_policy: REJECT
    - {id: R03, sources: [NET_AMT, TAX_AMT], target: GROSS_AMT, op: ADD, null_policy: REJECT}
    - {id: R04, source: ST_CD, target: STATUS_CD, op: LOOKUP, lookup: status_codes, unmapped_policy: REJECT}
    - {id: R05, target: USE_YN, op: CONSTANT, value: "Y"}
  unmapped_source:
    - {source: OLD_FLAG, disposition: EXCLUDE, reason: 폐기 예정 가상 컬럼, approval_required: true}
migration:
  mode: FULL
  source_freeze: REQUIRED
  target_policy: EMPTY_TARGET
  reject_policy: BLOCK_CUTOVER
  parameters: {}
validation:
  - {id: V01, check: ROW_COUNT_EQUAL, severity: BLOCK}
  - {id: V02, check: PK_SET_EQUAL, severity: BLOCK}
  - {id: V03, check: ROW_COMPARE_BY_KEY, severity: BLOCK}
  - {id: V04, check: SCHEMA_CONTRACT_MATCH, severity: BLOCK}
  - {id: V05, check: REJECT_COUNT_ZERO, severity: BLOCK}
---

# 영업 연락처·금액 변환

가상 데이터 전용. 실제 운영 데이터나 DB 접속 정보 없음.

- SALE_ID, SALE_DT, MEMO: 정의가 동일하므로 자동 복사.
- TEL_AREA + TEL_LOCAL → PHONE_NO: 구분자 결합.
- BRANCH_PATH → REGION, BRANCH_NO: 정확히 두 개 분리, 빈 조각 또는 개수 불일치는 오류.
- NET_AMT + TAX_AMT → GROSS_AMT: 정확한 Decimal 덧셈.
- ST_CD → STATUS_CD: 승인본에 고정된 매핑표.
- USE_YN: 상수 Y.
- OLD_FLAG: 제외 사유 업무 승인.

실습: `lab-init ./local-lab/ct column-transform`. 기존 두 예제와 별도의 폴더를 사용하고 웹에서 승인본을 발급한다.
