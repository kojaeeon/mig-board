# Oracle Free 로컬 이관 실습

Oracle AI Database 26ai Free Windows x64를 사용한다. Tibero 호환성 최종 검증을 대체하지 않는다.
앱 관리 DB는 SQLite로 유지하고 이관 원본·대상만 Oracle Free의 서로 다른 사용자 스키마에 저장한다.

## 설치

공식 미디어: https://www.oracle.com/database/free/get-started/

- 버전: 23.26.4 Windows x64 (Oracle AI Database 26ai Free)
- ZIP SHA-256: `7088ad2ef6c34c85c697f20babefea8a5f5cc3369b5b83b5165b981335ce29a7`
- 설치 위치: `C:\OracleFree26ai`, SID: `FREE`, PDB: `FREEPDB1`, 리스너 포트: `1521`
- 기존 OracleServiceFREE가 있으면 설치 스크립트는 중단하며 기존 DB를 보존한다.

저장소 루트에서 실행한다. Windows 관리자 권한 승인이 필요하다.

```powershell
powershell -ExecutionPolicy Bypass -File scripts/oracle-free/Install-OracleFree.ps1
```

설치 상태는 `data/oracle-free/install-status.txt`, 설치 로그는 같은 폴더의 `setup.log`에 기록된다.
설치 로그·응답 파일·암호 파일은 Git에서 제외한다. `credentials.json`의 암호는 무작위 생성하며 해당 폴더는 현재 사용자·관리자·SYSTEM만 접근하도록 제한한다.

## 스키마 준비

```powershell
powershell -ExecutionPolicy Bypass -File scripts/oracle-free/Provision-OracleFree.ps1
```

`MIG_SOURCE.MIG_ACCOUNT`에 합성 데이터 12건을 넣고 `MIG_TARGET.MIG_ACCOUNT`는 비워 둔다.
계좌번호 문자열(앞자리 0), 한글 이름, 음수·0·소수 금액, 날짜·시각, NULL 메모를 포함한다.
두 계정에 CREATE SESSION과 USERS 테이블스페이스 30MB 할당량만 설정한다. 계정·테이블은 SYS가 생성한다.
기존 계정이나 테이블을 삭제하지 않으며 재실행 시 준비 완료 표식이 있으면 기존 데이터를 보존한다.

## 앱 실행과 화면 사용

기존 MIG BOARD 8080 서버를 종료한 뒤 실행한다. 또는 `-Port 8081`을 지정한다.

```powershell
mvn -B -ntp package
powershell -ExecutionPolicy Bypass -File scripts/oracle-free/Start-OracleSandbox.ps1
```

1. 관리자 로그인 → 이관 계획 → **Oracle Free 실습 계획 만들기**.
2. 전용 원본·대상 연결과 5개 컬럼 승인 매핑, 실습 계획이 저장된다.
3. 이관 검증에서 원본 12건·대상 0건을 비교하고 **사전 점검**한다.
4. 이관 수행에서 복사한다. 대상이 비어 있을 때만 동작하며 배치 실패 시 대상 트랜잭션을 롤백한다.
5. 사후 검증에서 건수·5개 컬럼 값·SHA-256 체크섬을 확인한다. 원본·대상 값은 화면에서 필드 이름과 함께 나란히 표시한다.

앱은 원본을 읽기 전용 트랜잭션으로 조회한다. 대상 테이블에 배타 잠금을 잡고 비어 있는지 다시 확인한 뒤 복사한다.
전용 로컬 URL, MIG_SOURCE/MIG_TARGET, 5개 승인 매핑 스냅샷이 일치하는 실습만 실행한다. 임의의 Oracle/Tibero 프로필 실행은 지원하지 않는다.
최대 500건인 소규모 실습이며 범용 이관 엔진이 아니다. 다른 사용자가 데이터를 바꾸면 사후 검증에서 현재 원본·대상 차이가 표시된다.
체크섬은 계좌번호 순으로 정렬한 5개 필드의 JSON 배열을 UTF-8로 인코딩해 계산한다. 원본·대상을 같은 형식으로 정규화하며 NULL·한글·소수·날짜를 포함한다.

## 다시 실습하기

MIG_TARGET 계정으로 `02_reset_target.sql`을 실행하면 실습 대상 데이터만 비워진다. 원본 데이터는 보존한다.
다음 스크립트도 같은 초기화 SQL을 실행한다. 대상의 기존 실습 복사본 12건을 지우는 명령이다.

```powershell
powershell -ExecutionPolicy Bypass -File scripts/oracle-free/Reset-OracleTarget.ps1
```

이후 새 실습 계획을 만들어 사전 점검부터 반복한다. 완료된 계획을 다시 실행하지 않는다.

## 통합 테스트

대상이 비어 있는 상태에서 아래를 실행한다. 성공 복사, 동일 건수의 값 변조 검출, 체크섬 차이, 대상 비어있음 검사,
여러 배치 중 실패 시 전량 롤백을 실제 Oracle에서 확인한다. 테스트 종료 시 대상은 비워 둔다.

```powershell
powershell -ExecutionPolicy Bypass -File scripts/oracle-free/Test-OracleSandbox.ps1
```

일반 `mvn test`에서는 실제 Oracle 통합 테스트를 건너뛴다. 암호는 위 스크립트가 자식 프로세스 환경 변수로만 전달하며 앱 DB나 API 응답에 저장하지 않는다.

## 접속 정보

- JDBC: `jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1`
- 사용자: `MIG_SOURCE` / `MIG_TARGET`
- 암호: 로컬 전용 `data/oracle-free/credentials.json` 확인. Git에 커밋하거나 공유하지 않는다.
- 프로그램 SQL: `mig-web/src/main/resources/mapper/oracle/OracleSandboxMapper.xml` (MyBatis).
- 최초 DDL·데이터 준비: `01_create_schemas.sql`.

## Windows 자동 생성 문제 복구

설치 미디어의 자동 DB 생성에서 관리자 암호 전달 오류가 발생해 OracleServiceFREE가 만들어지지 않는 경우,
프로그램 재설치 대신 다음을 실행할 수 있다.

```powershell
powershell -ExecutionPolicy Bypass -File scripts/oracle-free/Create-OracleDatabase.ps1
```

이 스크립트는 Oracle이 제공한 DBCA 응답 파일 템플릿에 로컬 암호를 넣어 FREE/FREEPDB1을 초기 생성한다.
기존 OracleServiceFREE 또는 FREE 데이터 파일이 있으면 덮어쓰지 않고 중단한다.
로그는 `data/oracle-free/dbca-create.log`에 기록한다. 관리자 암호 파일은 Git에서 제외된 접근 제한 폴더에 보관한다.

## 테이블·컬럼 주석

최초 스키마 준비 시 `03_comments.sql`도 실행해 원본·대상 계좌 테이블 2개와 각 테이블의 5개 컬럼에 한글 주석을 등록한다.
이미 준비된 DB에는 FREEPDB1의 SYS 계정으로 이 SQL 파일만 실행할 수 있다. 데이터 행은 변경하지 않는다.
DBX에서 새로고침하면 계좌번호, 고객명, 잔액, 개설일시, 메모 설명을 확인할 수 있다.
