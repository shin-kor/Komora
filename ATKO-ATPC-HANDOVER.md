# ATKO · ATPC 개발 인수인계

기준일: 2026-12-18 (KST). 이 문서는 두 앱의 연계 개발을 재개하기 위한 상태 스냅샷이다. **소스 기준으로 다시 분석하고 진행하되, 미검증 기능을 완료했다고 판단하지 않는다.**

## 1. 저장소 및 빌드

| 구분 | 저장소 / 실제 개발 브랜치 | 기능 기준 커밋 | 마지막 확인된 빌드 |
|---|---|---|---|
| ATPC (AToon-PC, Windows WPF .NET 8) | [shin-kor/AToon-PC](https://github.com/shin-kor/AToon-PC/tree/main) / main | 31ada443c4de20a516d34689e7396a8c9f3ab795 | [#65 성공](https://github.com/shin-kor/AToon-PC/actions/runs/50079568109) |
| ATKO (Komora Android 내 Atoon 전용 기능) | [shin-kor/Komora](https://github.com/shin-kor/Komora/tree/komora-dev) / **komora-dev** | 89bc18354a1bc9b7ec1bc7bd72121283233b1337 | [#206 성공](https://github.com/shin-kor/Komora/actions/runs/50079561914) |

- Komora의 master는 개발 대상이 아니다. 기존 Komikku 백업 Google Drive 기능과 Atoon 전용 동기화를 혼동하지 않는다.
- 배포: PC [EXE artifact](https://github.com/shin-kor/AToon-PC/actions/runs/50079568109/artifacts/17130140355), Android [arm64 APK artifact](https://github.com/shin-kor/Komora/actions/runs/50079561914/artifacts/17129396057). GitHub 로그인 필요, 보존 기간 만료 가능. 이 링크는 기능 기준 빌드이며 문서 커밋과 무관하다.
- 양쪽 빌드 성공은 CI 기준. E-2 실제 재시작/갱신 검증 결과는 아직 사용자에게서 확인받지 못했다.

## 2. 목표 및 사용자 확정 요구사항

ATKO 서재와 ATPC 다운로드 목록을 양방향 동기화한다. 각 앱의 DB가 각자의 주 저장소이며, 전용 서버를 운영하지 않고 개인 Google Drive에 JSON만 교환한다.

- ATKO → ATPC: 다운로드 없이 작품/회차 목록 등록. 원본 ID로 제목/썸네일/태그 등 최소 정보를 표현하고, 사용자 요청 시 HDown2로 다운로드하여 WebP + ZIP 저장.
- ATPC → ATKO: 다운로드한 신규 작품은 ATKO 서재에 미다운로드 상태로 등록. 자동 이미지 다운로드하지 않는다.
- 양방향 공유: 원본 ID 및 메타데이터, 사용자 작품명·회차명·회차 순서·대표 회차, 병합·분리, 별점, 선호 작가/태그와 색상.
- 독립 관리: 열람 횟수, 읽기 진행 상태, 이미지/ZIP/캐시, 다운로드 유무, 파일 시스템 경로, 기기 설정.
- 목록 삭제는 양쪽에서 제거하지만 실제 파일을 보존한다. ATPC 로컬 파일만 삭제하면 해당 회차만 미다운로드 전환, ATKO 서재 유지. 보존된 ZIP 스캔으로 삭제 목록이 부활하지 않도록 한다.
- 최초 통합은 ATKO 기존 서재 + 원본 ID가 확인되는 신규 ATPC 작품. 과거 ZIP의 대량 등록/추측 매핑은 제외.
- ATPC 단일 목록 통합 표시 및 다운로드 상태 필터. 병합 작품은 미다운로드 전체/개별 회차 다운로드.
- 동기화 실행: 명시적인 수동 버튼만 사용 (2026-12-17 사용자 변경 확정, 자동 동기화 제외). 일반 필드는 최신 변경, 구조(병합/분리) 충돌은 사용자 확인.
- 외부에서 같은 개인 Drive에 접근 가능해야 한다. 사용자 제한/서비스 공개 운영 정책은 **보류**. OAuth Production이 모든 Drive 데이터의 공개 공유를 뜻하지 않는다.

## 3. 단계별 진행상황

| 단계 | 상태 | 상세 |
|---|---|---|
| A 설계 | 설계 및 예시 완료 | 공통 ID/JSON, 충돌·파일 보존 정책. E-1에서 실제 Drive 테스트 성공 |
| B ATPC 내부 모델 정비 | 구현 완료(기존 CI/사용자 검증 기반) | 원본과 파일 분리, 원본 ID/메타데이터, 파일 없는 회차, 다운로드 상태/삭제 정책 |
| C ATPC 저장소/메타데이터/UI | 구현 반영 | 실경로 Root 및 가상 하위 폴더, Main 1개, 별점·선호, 그룹/커스텀, 페이징/성능/UI |
| D ATKO 내부 연계 준비 | 구현 반영, 통합 검증 대기 | 로컬 snapshot·journal·outbox·구조 적용 및 복구 기반. 실제 Drive transport 미연결 |
| E-1 Drive 연결 검증 | 사용자 성공 확인 | ATPC·ATKO 같은 테스트 폴더에 임의 JSON 작성/상대 파일 읽기 |
| E-2 인증 지속 | 양쪽 구현 및 빌드 성공 | 재실행 인증 유지·자동 갱신·기기별 연결 해제. **실기기 재실행 테스트 결과 대기** |
| F 실제 서재 동기화 | **미완료** | 최초 통합, 안전한 전송/수신 적용·중복 방지, 충돌 UI, 수동 동기화 |

### ATPC 기존 UI/저장소 요구사항 (유지)

- Root는 실제 파일시스템 경로가 있는 저장소. Root 추가 때 경로 입력, 아래에는 가상폴더. 전체작품/미분류 전역 Root 제거. Main은 반드시 한 개, 동기화 대상은 Main의 원본 ID가 있는 관리 작품만.
- 여러 일반 자료 ZIP은 별도 Root에서 관리. 경로 예시는 D:\Desktop\새 폴더1 / 새 폴더2. 기존 파일 자동 이전 금지.
- 1페이지 1000개, 이전·페이지 번호·다음. 2500개 이상 폴더 전환/초기 시작 로딩 표시, 백그라운드 목록 조회·썸네일 캐시.
- 목록 태그 숨김, 별점은 별 모양 개수 표시, 등록순/별점순/읽은 횟수/작품명/랜덤, 오름·내림, 안정적 랜덤 페이지. 섬네일 확대 범위 및 상단 컴팩트 정렬.
- 헤더 저장소 설정 제거, 일괄 다운로드/새로고침 등 저장소 쪽, 뷰어 설정 라이브러리 하단. 정보 수정·그룹 관리 등은 상세에서 접근. 별점 UI 버튼 테두리 개선.
- HDown2는 작품 URL 기반 목록 수집/다운로드 모듈. WebP 원본 우선, 필요한 경우 포맷 변환, ZIP 최종 저장. 기존 503 대응 및 도메인 설정 유지. 정상 작동하는 다운로드 방식을 불필요하게 교체하지 않는다.
- 과거 성능 비교(사용자 기록, 같은 콘텐츠): HD1 108초 / HD2 50초 / 기존 다운로더 17초. AVIF→WebP 변환이 주된 병목이었으며 원본 WebP 선택으로 개선. 다운로드 성능의 추가 실측은 별도 진행.

### ATKO 기존 기능 (유지)

Atoon 전용 서재/최신/인기, 원본/회차 메타데이터·작품 병합/분리·커스텀 제목 및 회차 별칭·대표·순서, 별점/열람 횟수, 선호 태그/작가·색상, 썸네일 및 미리보기 캐시, 원본 상세/뷰어. 일반 Komora 서재 및 다른 Vendor에 동기화 작업이 영향을 주지 않도록 분리한다.

## 4. 소스 진입점

ATPC (저장소 루트):
- LibraryStore.cs: SQLite 스키마/마이그레이션. chapter.file_id nullable, chapter_origin, chapter_storage, storage_folder, work_sync_group, work_title_override, detached_archive, user_preference. OriginalInfo/SyncWork/SyncRating, Originals(), RegisterOriginal(), SyncWorks(), ApplySyncGroup(), SetOriginalCustom(), SyncRatings(), SetSyncRating(). Main 포함 여부와 삭제/파일 보존 테스트 확인.
- MainWindow.xaml / MainWindow.xaml.cs: 저장소/작품 목록/상세, 로딩·1000개 페이징, Drive 연결 테스트(OpenDriveTest), startup smoke test.
- HDown2Provider.cs / DownloadEngine.cs / DownloadWindow.cs / ArchiveMetadata.cs: 원본 ID/이미지 목록, WebP+ZIP 다운로드, metadata 기록. ThumbnailCache.cs/CoverTile.cs: 표지 캐시·목록 렌더.
- DriveProbe.cs: 제한된 테스트 폴더 검증/JSON 송수신, Desktop OAuth PKCE loopback, offline refresh.
- DriveCredentials.cs: DPAPI CurrentUser 보안 파일 저장/복원/삭제. AToon-PC.csproj: ProtectedData 의존성. 현재 실제 서재 동기화 전송 엔진과 PC durable outbox/inbox는 별도 구현/검증 필요.

ATKO (app/src/main/java/eu/kanade/tachiyomi/ui/komora/atoon/):
- AtoonDatabase.kt: 캐시/사용자 DB, sync_group_identity, sync_state, sync_outbox, sync_inbox, sync_conflict, 복구 journal. 기존 데이터 보호.
- AtoonLibraryRepository.kt / AtoonMergeService.kt / AtoonUserData.kt: 서재 조회 및 구조 변경, 그룹 복구, 사용자 값 변경. mutex 및 기존 merge journal 존중.
- AtoonSyncSnapshot.kt: 공통 snapshot 및 ID/그룹 매핑.
- AtoonSyncJournal.kt: diff, expected revisions, 구조 검증, 이벤트 생성.
- AtoonSyncStructure.kt: 구조 적용 및 복구.
- AtoonUserData.kt: syncSnapshot / syncInitializeJournal / syncCheckpoint / syncAcknowledge / syncApplyStructure / syncSetStandaloneMembership / syncSetRating / syncSetPreference. 개별 메서드 존재와 완전한 전체 transport는 구분한다.
- AtoonDriveProbe.kt / AtoonDriveProbeScreen.kt / AtoonSettingsScreen.kt: E-1/E-2 테스트 UI 및 OAuth. 단순 probe를 실제 서재 전송 엔진으로 착각하지 않는다.
- app/src/test/java/eu/kanade/tachiyomi/ui/komora/atoon/의 AtoonSyncJournalTest.kt / AtoonDriveProbeTest.kt 참고.

## 5. E-2 인증 정책 및 설치 후 테스트

- 같은 Google Cloud 프로젝트의 Desktop / Android OAuth 클라이언트 각각 사용. Drive API 사용, OAuth Production 전환은 사용자가 이미 수행.
- Desktop JSON 콘솔: https://console.cloud.google.com/auth/clients. Android는 등록된 앱 ID와 설치 서명 설정에 맞는 OAuth 클라이언트 사용. APK에 desktop OAuth JSON/secret 삽입 금지.
- ATPC: PKCE + loopback, access_type=offline, prompt=consent select_account. refresh token + client 정보만 DPAPI CurrentUser로 암호화해 %LOCALAPPDATA%/AToon-PC/drive-auth-v1.bin 저장. 테스트마다 액세스 토큰 갱신. invalid_grant면 저장 인증 해제; 일시적 네트워크 오류는 기존 저장 정보 유지.
- ATKO: Google Play services AuthorizationClient의 authorize 재호출. 앱은 OAuth 토큰 자체를 디스크에 저장하지 않고 연결 opt-in과 가능한 계정 선택 정보만 저장. 별도 자동 재동의 팝업 대신 필요 시 Google 계정 인증 버튼. HTTP 401 시 캐시 토큰 삭제를 시도하고 사용자 재시도 안내; 업로드가 이미 수행됐을 가능성이 있어 자동 재전송 금지. 계정 식별 정보가 SDK 응답에서 없는 경우도 있으므로 실제 동기화 namespace/계정 결속 검증은 F에서 강화한다.
- 기기별 연결 해제는 로컬 설정 제거이며 Google 계정 전체 권한 철회가 아니다. refresh token 영구 유효 보장 없음. OAuth 토큰/JSON 비밀/실제 개인 Drive ID를 저장소·문서·로그에 기록하지 않는다.
- 테스트 폴더 이름 AToon-Sync-Test-v1, marker AToon connection test v1, 임의 probe JSON만. 실제 서재 데이터 전송하지 않는다. 기존 테스트 폴더 ID를 양쪽에서 동일하게 입력(모르면 PC에서 새 테스트 폴더 생성 후 ID 복사).
- **다음 채팅에서 먼저 확인**: PC와 Android 각각 최초 인증·JSON 송수신 테스트 → 완전 종료 → 재실행 → 별도 로그인 없이 테스트 성공 확인 → 실패하면 재인증/로그 확인. 이 결과가 E-2 사용자 승인 게이트다.

## 6. 공유 규격 및 안전 정책

기계 스키마/예시는 [ATPC docs/sync](https://github.com/shin-kor/AToon-PC/tree/main/docs/sync)에 보존한다. Phase A 문서는 당시 설계 초안이라 진행상태 문장은 과거 기준이며 최신 상태는 이 인수인계 문서를 우선한다. 최신 소스와 불일치하면 분석 후 명시적으로 정정.

- 원본 ID는 atoon:<숫자 ID>, 도메인 변경은 동일 데이터셋 확인 시만 허용. 파일명·제목·해시·로컬 PK로 ID 추측 금지.
- 그룹 UUID, 설치별 writer UUID, writerId:seq 이벤트 ID, schemaVersion=1, namespaceId. writer 단위 불변 JSON 배치 권장. 상대 writer 파일 덮어쓰지 않음, Drive 파일 ID 기준으로 폴더 식별, 테스트 폴더와 운영 namespace 분리.
- 수신 중복 eventId 무시, payload 불일치 격리, sequence gap 건너뛰지 않음, 미지원 schema/namespace 불일치 적용 금지.
- 일반 필드별 LWW (UTC + writer/seq 동률 판정), 구조 변경 expected revision으로 충돌 감지. 원본 메타데이터 변경이 목록을 되살리지 않도록 tombstone과 멤버십 분리.
- 로컬 파일·읽기 상태는 전송하지 않고, 원격 적용 중 같은 변경 outbox 재생성 방지. DB transaction/복구 journal, 연결 실패나 재실행에도 로컬 앱 정상 작동.

## 7. 권장 후속 구현 순서 (F)

1. E-2 사용자 검증 결과 확인. 실패 시 필요한 파일만 수정/빌드.
2. 양쪽 최신 소스와 스키마 비교, ATPC journal 상태/outbox/inbox/충돌 저장 및 ATKO 일반 data 이벤트 수신 누락 여부 점검. 실제 라이브러리와 분리된 fixture 테스트 우선.
3. F-1 공유 JSON transport 및 운영 namespace 메타데이터: 같은 계정/폴더 확인, schema/ID/크기/sequence 검증, 배치 upload/ack 및 download/de-dup. 신규 테스트 namespace에서 양쪽의 임의 이벤트를 실제 송수신.
4. F-2 최초 통합 preview: 기존 ATKO 서재 + Main의 동기화 적격 ATPC 작품, 원본 ID 중복 제거, 병합 충돌 분리 표시, 사용자가 확인한 데이터만 적용. 기존 파일/목록 비파괴, 백업 및 복구 계획.
5. F-3 일반 정보/멤버십/별점/선호 양방향 적용. 메타데이터만 있는 회차 표시 및 다운로드 연결. 파일 보존 목록 삭제, 로컬 파일 단독 삭제 처리.
6. F-4 그룹 구조 이벤트 및 명시 충돌 해결 UI. 회차 순서/대표/별칭, 교차 기기 수정, 중단/재시작 복구, 충돌 양쪽 수렴.
7. F-5 수동 동기화만 유지, 연결 상태·대기·오류/재시도·마지막 동기화 시간. 오프라인 후 복귀, 네트워크 장애, 중복 업로드, 2500개 데이터 성능 검증.
8. 최종 실사용 전 시나리오 테스트 및 승인. 필요 시 접근 사용자 범위/권한 정책을 별도로 결정.

F의 세부 분할은 다음 구현을 위한 권장 순서이며 사용자 확정 사항은 2장의 요구사항을 기준으로 한다. 현재 실제 데이터 동기화 자동 활성화 금지.

## 8. 개발 진행 방식 (사용자 요청)

- 매 단계 시작 전 최신 실제 브랜치 소스 분석. 기존 검증 코드 우선 활용, 기능 중복/불필요한 리팩토링 금지.
- 최소 커밋·최소 빌드: 단계별 필요한 파일을 한 커밋으로 묶어 push하고 CI 빌드 요청까지. 사용자가 상태를 직접 확인한 후 다시 요청하므로 빌드 완료까지 반복적으로 기다리거나 폴링하지 않는다.
- 파일 요청 시 최신 성공 artifact(PC EXE / Android arm64 APK)의 실제 ID를 확인하여 다운로드 링크 제공. 빌드 성공과 실기기 성공을 구분.
- **새 채팅 시작 문구 예시:** “ATKO-ATPC-HANDOVER.md를 두 저장소의 main / komora-dev에서 확인하고 E-2 테스트 결과에 이어 Phase F를 소스 분석 후 개발·빌드 요청까지 진행해. 최소 커밋/빌드 원칙 유지.”

## 9. 후속 진행 스냅샷 (2026-12-17)

- E-2는 사용자 요청으로 정상 통과를 **가정**하여 진행했다. 실제 재실행 인증 테스트 미확인.
- F-1a: ATPC #50, Komora #189 CI 성공. 실제 시험용 Drive 송수신 및 재실행 테스트는 아직 미확인.
- F-1b + F-2 준비를 묶어 구현: 공통 v1 배치 규격 검증, 운영용 폴더 marker/namespace/소유자 검증, immutable 배치 전송+재조회 ACK, 별도 SQLite의 namespace-bound 송신 대기/수신 staging, event ID/sequence 충돌·중복 검사. ATPC read-only snapshot 추출 및 양쪽 최초 통합 비교 로직. 라이브 서재 변경 및 UI 연결 없음. 이번 CI 결과는 Actions에서 확인.
- 신규 진입점: ATPC SyncWire.cs, SyncTransportStore.cs, SyncInitialPreview.cs, DriveProbe.ExchangeSync/CreateSyncFolder; ATKO AtoonSyncWire.kt, AtoonSyncTransportStore.kt, AtoonInitialPreview.kt, AtoonDriveProbe.exchangeSync. 기존 fixture 연결 테스트와 운영 전송은 별개.
- **다음 작업:** 운영 namespace 명시적 등록/계정 결속 및 안전한 초기 snapshot 교환/preview UI, PC 실제 라이브러리 snapshot-diff 및 기존 Android journal outbox와 transport staging 연결(ACK bridge), 적용 DB/revision/inbox 원자성 및 복구, 일반 데이터 LWW와 구조 충돌 처리. 실제 데이터 동기화 및 자동 활성화는 사용자 승인 이후에만.
- 현재 transport staging은 수신 검증 보관만 수행하며 적용 inbox가 아니다. 재실행/실기기/Drive 실패·중복 시험 및 배치 크기/히스토리 제한(256개) 개선, schema parser 상호 운용 검증이 남아있다. Drive 목록의 eventual consistency 때문에 물리적으로 동일 파일이 중복 생성될 수 있으나 staging은 같은 이벤트를 중복 적용하지 않는다. 현재 Android JSON 파서의 중복 객체 키 감지는 추가 보강 대상이다.
- 이후에도 서로 의존하는 개발 작업을 최대한 묶어 저장소별 커밋 1회/빌드 1회 기준으로 진행하되, 데이터 변경 전 명시적 승인 및 안전성 테스트 유지.

## 10. F-2 운영 연결 및 최초 통합 미리보기

- 직전 F-1b 기반 CI: ATPC #51 및 Komora #191 성공. #190은 import-ordering 교정 후 재빌드. 실제 장치 검증은 미확인.
- ATPC Google Drive 연결 화면에서 운영 폴더를 생성하고 namespace:folder ID 연결 코드를 복사. ATKO의 동일 연결 화면에 붙여 넣는다. 각 기기에서 명시적으로 "서재 정보 전송 및 비교"를 실행한다. PC → 모바일 → PC 순으로 실행하면 양쪽 비교 결과를 확인할 수 있다.
- 운영 폴더명/description/소유자 확인, 실제 서재 snapshot의 공통 규격 필드 검증, 별도 immutable preview 파일, 동일 snapshot 재사용, 최대 12 MiB/300개 preview 파일 제한, 다른 동일-source 기기 감지 시 중단, PC snapshot 읽기 트랜잭션, 비교 결과 PC 전용/Android 전용/공통/구조 충돌/원본 정보 차이/정보 보완 필요 표시. 이미지/ZIP/파일경로/로컬 ID/열람 횟수는 전송하지 않는다.
- 신규 코드: ATPC SyncPreviewPacket, DriveProbe.ExchangeInitialPreview, LibraryStore.CaptureSyncPreview; ATKO AtoonPreviewPacket, AtoonDriveProbe.exchangeInitialPreview, Drive 연결 화면 UI. 양쪽 packet 테스트 추가.
- 현재 UI는 실제 작품 정보의 명시적 개인 Drive 전송 및 비교만 수행. **최초 통합 적용, 최신 preview 고정 및 적용 승인, 양쪽 실제 저널/outbox bridge, 일반 데이터 LWW와 충돌 처리, 자동 동기화는 미구현.** 사용자 검증 없이 실제 서재 자동 변경 금지. 실제 Drive 테스트 및 대량 데이터 성능 확인 필요. 과거 preview JSON은 자동 삭제하지 않으므로 운영 폴더 변경 시 이전 파일이 유지된다.

## 11. F-2 최초 통합 적용 (이번 개발)

- 사용자 확인: 직전 CI ATPC #52, ATKO #192 성공. 실제 운영 미리보기에서 모바일 전용 6, PC 전용 0, 공통/구조 충돌/정보 보완 0 표시. PC의 직접 만든 ZIP은 원본 ID가 없어 제외되는 것이 정상.
- 명시적 비교 후 "비교 결과 최초 통합 적용" 버튼 및 확인 창을 연결. 승인한 snapshot을 다시 비교하고, 상대 정보 또는 현재 서재 변경 시 중단. 동일 namespace 최초 통합 완료 후 다시 적용하지 않는다. 시작/자동 동기화 및 일반 변경 이력은 아직 연결하지 않는다.
- ATPC: SQLite 단일 트랜잭션으로 누락 원본, 단편 사용자 이름, 완전히 신규인 그룹의 순서/대표/별칭, 새 원본의 별점 및 누락 선호를 MAIN에 반영. 기존 원본 및 별점은 덮어쓰지 않으며 보존 ZIP은 재등록하지 않는다. 제목/작가/태그/페이지 수/미보유 표시/원격 표지 URL은 기존 목록과 캐시 사용. 표지 원격 조회 실패 시 기본 상태. 실제 다운로드는 별도 기존 HDown2 사용.
- ATKO: 누락 단편 원본과 별점/누락 선호를 기존 안전한 로컬 어댑터로 적용. 현 단계 PC에서 넘어오는 병합 구조 및 사용자 지정 제목/회차명은 적용 전 명시적 중단. 공통 원본 정보 변경/충돌은 해결하지 않는다. Android는 두 DB에 걸쳐 개별 기록을 반영하므로 중단 시 새 미리보기부터 재시도하며 완료 마커는 전체 성공 후 기록한다. 지속 동기화/ tombstone/구조 복구 저널 통합은 후속 단계.
- PC smoke fixture에 실제 신규 원본 import, 미다운로드 상태, 페이지 수, 썸네일 URL, 별점 및 중복 적용 거부 테스트 추가. 이번 양쪽 빌드 및 실기기 확인 필요. 표지 이미지/ZIP/읽기 횟수/읽기 진행/기기 경로/다운로드 상태는 전송하지 않는다.

## 12. F-2 보완 및 F-3a 수동 별점·선호 증분 동기화 (2026-12-17)

- 직전 CI ATPC #53 / ATKO #193 성공 확인. 최초 통합 실제 기기 적용 결과는 사용자에게서 별도로 확인받지 못함. 사용자 개발 진행 승인에 따라 후속 구현, 자동 실행 없음.
- ATKO: 최초 통합에서 완전히 신규인 PC 병합 그룹(원래 UUID, 순서, 대표, 회차 별칭)과 신규 단편 작품명 override를 기존 native 원본 준비 및 구조 복구 journal 경로로 반영. 신규 단편 회차 별칭은 여전히 미지원이며 기존 공통 작품 구조/사용자 이름 충돌은 자동 덮어쓰지 않는다. PC의 최초 통합 누락 별점 반영 범위 및 양쪽 태그 선호 정규화 보완.
- "지금 동기화 (별점·선호)" 버튼을 양쪽 연결 화면에 추가. **양쪽 최초 통합 적용 및 같은 연결 코드, 멤버십/그룹·별점·선호 색상 동일 상태에서 첫 실행으로 명시적 기준점을 설정**. PC → 모바일 → PC 비교 후 양쪽 버튼으로 기준점 설정, 이후 값 변경 및 PC/모바일 버튼 실행으로 시험. 기준점 불일치 시 중단; 이전 최초 통합 마커를 삭제하거나 새 폴더로 강제 전환하지 않는다.
- 수동 변경 이력: 공통 v1 data 이벤트를 생성하는 SQLite baseline/outbox/inbox 및 transport ACK bridge, 설치별 peer writer 고정/Drive 파일 소유 확인, 별점(최초 통합된 원본/그룹만) 및 선호 등록·해제·색상 변경. 사용자 UI 편집 시각 저장, UTC 시각/writer/숫자 seq 순으로 비교, 이미 적용한 변경 뒤의 로컬 수정은 논리적으로 단조화. 일반 데이터와 inbox/기준점/clock은 로컬 SQLite 트랜잭션에 함께 커밋; 네트워크 실패 시 기존 outbox로 재시도. PC/ATKO 각각 단일 운영 namespace 연결이며 교체/재등록 UI 없음.
- 기존 초기 서재 snapshot의 비지원 섹션(original, membership, group, standalone)은 baseline에 그대로 보존; 신규 작품/삭제/메타데이터·구조 변경 이력은 아직 전송하지 않음. 기준점 이후 등록 작품의 별점도 후속 멤버십 bridge 전까지 전송 보류. 미지원 이벤트가 수신되면 inbox 적용하지 않고 중단. 실제 데이터 자동 변경/자동 동기화는 활성화하지 않음.
- PC LibrarySync.cs/SyncSettingsJournal.cs 및 Android AtoonSettingsJournal.kt/AtoonUserData.kt/AtoonDatabase.kt(11→12 migration). 기존 transport의 256 batch history, 256 KiB batch limit 및 수동 이벤트 단위 batch 사용은 이번 시험 단계 제한. 장기 운영 전 batching/compaction 필요. 기존 Android sync_state/outbox/inbox를 사용하며 settings clock은 revisions의 rating/preference 경로에 저장; 추후 구조 bridge는 구조 revision 경로와 분리해야 한다. PC도 baseline/outbox를 후속 대상과 연결할 것.
- PC smoke에 baseline/변경 발생·ACK·중복 수신·반향 방지 검사, Android 순수 journal 테스트에 settings diff, 이름 표기 정규화, 최신 시각/숫자 seq 동률·기준점 비지원 영역 보존 검사 추가. 실제 CI 및 두 기기의 오프라인/재시작/동시 수정/회차 그룹 등록 검증 필요.
- **남은 순서:** F-3b 원본 메타데이터/단편 이름/멤버십 신규 등록·삭제 및 tombstone을 위 기준점/저널에 통합, Android 양쪽 DB 원자성/복구, F-4 구조 변경 충돌 및 명시 처리, F-5 오류/상태 UI (자동 동기화 제외). 이미지·ZIP·읽기 횟수·읽기 진도·다운로드 유무는 계속 기기별 운영.

## 13. F-3b-1 단편 신규 등록·삭제 수동 증분 동기화 (2026-12-17)

- 기존 F-3a 기준점/연결 및 별점·선호 흐름 유지. 기존 "지금 동기화" 버튼에서 신규 단편 멤버십을 함께 처리한다. **양쪽 모두 이번 버전으로 업데이트한 후 사용** (기존 클라이언트는 새 이벤트 종류 수신 시 중단).
- 신규 단편은 v1 original put(제목, 원본 URL/ID, 작가, 태그 및 있는 경우 표지 URL/페이지 수) → membership put(standalone) 순으로 별도 outbox 이벤트에 기록한다. 원본 메타데이터만 먼저 수신해도 서재 등록하지 않는다. 기존 로컬 원본은 보존하고 중복 등록/다른 그룹 충돌은 중단한다. 신규 단편의 별점은 멤버십 반영 후 대상에 포함된다.
- 단편 서재 삭제는 membership put(removed)으로 전송. PC는 MAIN의 명시적 작품 삭제만 전송하고 경로 누락/불완전 원본 및 병합 변경을 삭제로 취급하지 않는다. ZIP은 보존하며 명시 삭제 marker 및 마지막 구조 revision으로 MAIN 재스캔 시 삭제된 원본 ID의 복제/이름 변경 ZIP도 자동 재등록하지 않는다. ATKO는 단편 favorite 해제만 수행하고 원본/회차/다운로드 삭제 없음. 구조 이벤트는 예상 revision 비교 및 inbox 멱등 처리, Android는 기존 common DB merge 복구 저널을 이용한다. 구조 충돌 시 자동 덮어쓰기 않고 스트림에서 중단한다.
- 기존 작품의 원본 메타데이터 수정, 단편 사용자 지정 제목·회차 별칭, 병합 및 그룹 구조 변화는 이번 단계에서 전송하지 않는다. PC/ATKO 공통 원본 metadata patch 및 단편 custom, F-4 병합·분리·순서·대표/별칭 및 충돌 해결, F-5 수동 상태 UI/장기 batching은 남는다. 기존 평가 이력 및 실제 이미지/ZIP/읽기 횟수·진도/파일 위치는 기기별 보존한다.
- PC smoke 신규 로컬/원격 등록, 메타데이터 단독 수신, 삭제 및 반향 방지; Android 순수 journal 등록·삭제 revision 테스트 추가. 현 작업 환경은 전체 체크아웃/SDK 및 dotnet·Gradle이 없어 로컬 빌드/Spotless 수행 불가; CI와 실기기 시험 필요. 이전 F-3a CI ATPC #54 / ATKO #194 성공 확인. 실제 기기의 양방향 단편 등록, 삭제 후 ZIP 재스캔, 동시 등록/삭제 및 재실행 시험은 아직 미확인.

## 14. F-3b-2 단편 메타데이터/사용자 이름 증분 동기화 (2026-12-17)

- 사용자 확인 및 GitHub Actions ATPC #55 / ATKO #195 성공. **이번 사용자 확정 변경: 자동 동기화 제외.** 앱 시작/변경/재연결 때 예약 실행하지 않고 명시적 "지금 동기화"만 사용. OAuth 인증 갱신과 로컬 캐시/복구는 그대로 유지.
- 양쪽 기준점에 동일하게 존재하고 현재도 단편인 원본에 한해 v1 original patch 및 standalone patch를 필드별 이벤트로 전송한다. 제목, 원본 URL, 작가/태그(알려진 비어 있지 않은 목록), 썸네일 URL 및 확인된 페이지 수(1~5000), 사용자가 지정한 작품명/회차명(또는 null로 복원). 원본 ID는 불변. 미확인/누락 메타데이터는 삭제 명령으로 보지 않는다. PC 수동 정보 수정은 단편 chapter_origin에도 반영하며 원본 정보와 사용자 이름을 분리한다. 필드별 UTC/writer/seq LWW clock 및 현지 표현 기준점 재기록으로 다른 필드 동시 수정과 반향을 방지한다.
- Android AtoonSyncMetadata: 기존 복구 저널에 sync-metadata/local-metadata를 추가해 native 작품 제목/표지 → Atoon 캐시 및 alias/inbox/revision을 복구 가능하도록 적용. 페이지 수 변경은 동기 커밋. 서재 소속/회차 ID/파일에는 손대지 않는다. Android 작품 상세의 이름 편집에서 두 사용자 이름을 따로 수정하거나 공란으로 원본 복원 가능; 회차 별칭은 상세 표시용이며 네이티브 다운로드 경로를 바꾸지 않는다. 원본 작가/태그는 Atoon 캐시와 전용 상세에 반영한다.
- 이번 활성 범위는 단편만이며 병합된 원본 및 그룹의 메타데이터/구조 변화는 F-4에서 다룬다. 미확인 목록/페이지/표지 삭제는 지원하지 않으며 빈 목록의 의미(명시적 제거 vs 미수집)는 추후 별도 정의 필요. 이전 버전은 patch를 받을 수 없으므로 양쪽 업데이트 후 수동 실행.
- PC smoke에 metadata/custom patch, 중복 무시, 반향, 원래 제목 복원 및 로컬 이름 이벤트 검증 추가. Android 순수 journal 필드 분리·누락 정보 보존·반향 테스트 추가. 로컬에는 전체 소스/Android SDK/Gradle/.NET이 없어 컴파일/Spotless는 수행 불가; CI 및 실기기 검증 필요.
- **남은 순서:** F-4 그룹 병합·분리/정렬/대표/회차 별칭 및 그룹 메타데이터, 구조 충돌 표시 및 수동 해결; F-5 수동 동기화 상태/오류/재시도/마지막 성공 시각, 대량 이벤트 batching/compaction 및 장기 검증. 자동 동기화 제품 범위에서 제외. 이미지/ZIP 및 읽기 기록/진도/다운로드 상태는 계속 기기별 운영.

- ATKO #196 실패 원인: AtoonWorkScreen.kt import 목록 중간의 KMK 주석으로 ktlint import-ordering 자동 정렬 불가. 주석을 import 블록 외곽으로 옮기고 전체 import 정렬. 검사 규칙 유지, 기능 변경 없이 재빌드. 컴파일/실기기 결과는 재빌드 후 확인.

## 16. F-4a 그룹 구조 및 병합 원본 메타데이터 수동 동기화 (2026-12-17)

- 직전 CI ATPC #57 / ATKO #197 성공 확인. PC 설정/클라우드 원클릭은 #57 반영. 자동 동기화는 계속 제외.
- 기존 v1 group/membership 구조 규격으로 병합·분리·회차 추가/제거·순서·대표·그룹 제목·회차 별칭을 양방향 전송. 그룹 변경은 현재 기준점 대비 변경된 group/membership 경로를 하나의 원자적 이벤트로 묶고 expected revision을 확인한다. 신규로 병합된 원본은 원본 정보와 단편 등록 이벤트를 먼저 큐에 넣은 뒤 그룹 이벤트를 보낸다. 그룹 제거/회차 제거는 PC에서 MAIN의 명시적 삭제 마커가 있는 경우만 제거로 간주하며 ID 불명/혼합/중복/MAIN 범위 제외를 삭제로 추측하지 않는다.
- PC LibrarySync: 기존 chapter ID, file 연결, 동일 UUID의 comic ID를 유지하며 영향받은 회차를 새/기존 그룹에 재배치하고 순서/별칭/대표를 설정한다. 삭제는 기존 DeleteWork 정책으로 ZIP을 보존한다. 기존 로컬 병합/분리와 동일하게 폐기된 comic의 work-level 로컬 열람 카운터는 재분배하지 않는다. Android AtoonSyncStructure: 기존 native 논리 그룹 및 common DB/merge 복구 journal을 재사용하고 원본 manga/chapter/파일을 유지한다. 분리된 단편은 기본 이름으로 시작한 후 송신측 단편 사용자 이름 patch를 적용한다.
- 원본 정보의 필드별 patch를 그룹 소속 원본에도 허용한다. 그룹 제목/대표/회차별 별칭은 구조 이벤트로 처리한다. PC 그룹 수준 수동 작가/태그 오버라이드 자체는 별도 공유 필드가 아니며 Android 그룹 네이티브 대표 표지 캐시의 추가 갱신은 후속 점검 대상이다.
- 동시 그룹 편집, 미일치 revision, 소속 충돌은 자동 덮어쓰기 없이 중단한다. 사용자 선택으로 충돌을 해결하는 UI와 막힌 양쪽 스트림의 명시적 수렴 절차는 F-4b에서 구현할 것. 현재 여러 그룹의 동시 변경을 한 이벤트로 전송하므로 큰 이벤트는 기존 256 KiB 제한에 걸릴 수 있다. 큰 변경의 connected-component 분할과 batching/compaction은 F-5에 포함한다.
- PC startup smoke에 그룹 재정렬/별칭/대표, grouped original patch, stale revision, 분리, chapter ID 보존, 로컬 병합 및 신규 그룹 원본 등록 순서, 명시 그룹 삭제 시험 추가. Android 순수 journal에 그룹 이벤트/분리/중복 revision 시험 추가. 전체 SDK/Gradle/.NET이 없는 현 환경에서 실제 컴파일/Spotless는 실행 불가; 양쪽 CI 및 실제 장치에서 테스트 필요. **두 프로젝트 모두 업데이트한 후 동기화**. 다운받은 회차의 파일 보존/중복 방지와 연결 재실행은 사용자 검증 필요.
- 다음 작업 F-4b 충돌 해결 UI/안전한 재시도·양쪽 수렴, F-5 수동 동기화 UI(ATKO 포함) 및 장기 운영 batching/compaction/실사용 테스트. 이미지, ZIP, 진도, 다운로드 상태, 열람 횟수의 동기화 및 자동 동기화는 제외.



## 17. F-4b 부분 / F-5 수동 운영 UI 및 전송 효율 개선 (2026-12-17)

- 직전 ATPC #59 및 Komora #198 CI 성공. 사용자 사정으로 실제 기기 테스트는 보류하고 개발 지속; CI 통과와 실제 데이터 검증을 구분한다. 자동 동기화는 계속 제외.
- F-4b: 양쪽에서 revision 충돌 시 이벤트 경로 및 현재/수신 그룹 이름·대표·구성·별칭을 보여준다. 대상 구조가 이미 동일하면 명시 승인 후 DB에 이력만 적용하고 동등 revision alias를 기록한다. 후속 expected revision은 해당 alias도 허용하되 실제 다음 구조 변경에서는 alias를 지운다. 서로 다른 제목/순서/대표/별칭 충돌 중 동일 그룹 UUID·동일 회차 구성이고 로컬 revision이 자기 writer의 것인 단일 group put에 한해, 양쪽이 명시적으로 PC 우선 승인하면 PC revision으로 수렴한다. PC는 상대 변경을 승인 후 수신 처리하고 모바일은 PC 이벤트를 기존 복구 journal로 적용한다. 승인 토큰은 이벤트·현재 기준점·revision·모드에 묶어 상태가 변경되면 재확인한다. 서로 다른 병합/분리/원본 소속, UUID가 다른 병합 충돌 및 복합 구조 변경은 계속 차단하며 임의 skip/삭제/덮어쓰기 금지. 일반적인 소속 충돌 해결 프로토콜은 후속 F-4b 잔여 범위다.
- F-5 ATKO: 연결 테스트 폴더/임의 JSON 테스트 영역 제거, Google Drive 동기화 설정에서 인증·운영 코드·최초 통합·기준점 설정을 관리. 등록 후 DB 고정 연결을 우선하고 최초 통합 메뉴를 숨긴다. 명시적 지금 동기화, 오류·충돌 안내, 마지막 성공 시각 로컬 저장. 진입 시 자동 동기화/인증 실행하지 않는다. ATPC의 기존 클라우드 즉시 동기화 유지.
- F-5 전송: 이미 전송 큐에 저장된 불변 batch 범위를 재조합하지 않고 신규 연속 이벤트만 최대 128건/256 KiB JSON으로 묶는다. 기존 큐와 겹치는 seq는 원문 동등성 확인 후 재사용. 원격 파일 목록은 이름의 writer/숫자 first seq 기준 정렬한 후 한 파일씩 검증·ACK/staging하므로 기존 256개 batch 메모리 제한 제거. Drive 파일 ID/name/version을 정확히 재검증한 경우에만 동일 버전 파일 본문 재다운로드 생략. Android transport DB v1→v2는 verified_file 테이블만 추가하고 기존 큐/인박스 유지. 적용 inbox의 연속 커서를 이용하여 수신 이벤트도 최대 128개씩 읽고 중단 위치부터 처리한다. 공통 v1 wire schema/namespace 및 기존 인증·DB 기준점 유지. Drive 원본 파일 삭제/압축 통합은 하지 않음.
- PC smoke에 revision 충돌 승인/alias 기반 후속 적용, 동일 그룹 PC 우선, 커서·batch packing·부분 큐 재시도·version 캐시 검증을 추가. Android 순수 journal 테스트에 alias 폐기/packing 검증 추가. 로컬 SDK/.NET/Gradle wrapper 부재로 실제 컴파일/Spotless/장치 검증 불가; 양쪽 CI 요청 및 사용 가능한 때에 실기기 검증. 최신 양쪽 버전 사용 권장.
- 잔여: 서로 다른 membership/group UUID를 포함하는 구조 충돌에 대한 양쪽 승인 기반 비파괴적 수렴, Drive 장기 history 10,000개 목록 안전 상한 및 단일 대형 구조 이벤트 분할/양쪽 ACK 기반 compaction, 데이터/네트워크 장애·재시작·대량 실기기 테스트. 이전 preview 파일/JSON 이력은 보존한다. 사용자 확정 독립 항목(이미지/ZIP/파일 경로·읽기 진도·횟수/다운로드 상태) 및 자동 동기화는 개발 대상 아님.

## 18. F-4b/F-5 후속: 독립 구조 이벤트 분리 및 장기 이력 조회 개선 (2026-12-17)

- 직전 ATPC #60 / ATKO #199 성공 확인. 두 앱의 실제 기기 테스트는 사용자 요청으로 계속 보류한다. 수동 동기화만 사용.
- checkpoint에서 병합/분리/그룹 편집의 old/new 그룹에 속하는 원본 ID로 연결 요소를 계산하고, 서로 독립적인 요소별로 구조 이벤트를 생성한다. 그룹 descriptor와 membership 변경, 그룹 사이 회차 이동 및 연쇄 그룹 변경은 함께 전송한다. 각 요소를 기존 planGroupStructure 및 expected revision으로 검증하고 전체 checkpoint는 기존 DB 트랜잭션/커밋 단위로 보존한다. 새 v1 규격/DB 마이그레이션 없이 기존 이벤트와 호환된다. 독립된 이름/순서 충돌은 기존 단일 그룹 PC 우선 승인 범위로 분리될 수 있다. 단일 연결 요소 자체가 256 KiB를 넘으면 여전히 안전 중단하며 임의 분리하지 않는다. 상대 writer의 연속 sequence 적용과 충돌 중단 원칙은 유지한다.
- 실제 운영 JSON 목록의 요청 pageSize를 100→1000으로 조정하고 최대 100페이지 및 50,000개 반환 항목 상한을 적용한다. 반복 page token 및 불완전 조회는 안전 중단한다. API가 짧은 페이지를 반환하는 경우 페이지 상한 때문에 50,000개 이전에도 중단할 수 있다. 기존 version cache 및 파일 검증, 원문 보존, ACK 정책 유지. 파일 자동 삭제/압축은 하지 않는다.
- PC startup smoke 및 Android 순수 journal 테스트에 독립 그룹 병합/분리, 연결된 회차 이동, 빈 변경, 순차 구조 계획 결과 확인(Android)을 추가했다. 현 환경은 전체 체크아웃/SDK/.NET/Gradle wrapper가 없어 로컬 컴파일·Spotless·실기기 검증 불가; CI 결과와 실제 양방향 검증은 별도 확인한다.
- **남은 구현**: 서로 다른 membership/group UUID 충돌의 명시 승인 기반 복구·양쪽 수렴, 단일 대형 연결 요소의 안전 처리, 양쪽 durable ACK 및 복구 가능한 checkpoint를 기반으로 한 장기 history compaction. 대규모/네트워크 장애·재시작/실제 서재 호환 검증은 별도 수행. 이미지/ZIP/읽기 진도 및 횟수/로컬 다운로드 상태와 자동 동기화는 제외한다.

## 19. F-4b 후속: 같은 원본 집합의 교차 UUID 병합 충돌 및 대형 이벤트 (2026-12-17)

- 직전 ATPC #61 / ATKO #200 CI 성공 확인. 자동 동기화 제외, 실기기 테스트 보류 정책 유지.
- 서로 다른 UUID로 **동일 원본 집합을 각각 신규 병합한 충돌**에 한해 양쪽 명시 승인으로 PC의 그룹 UUID·이름·회차 순서·대표·별칭을 선택할 수 있다. 실제 로컬 불변 outbox의 신규 그룹 put 및 전체 membership put, 동일 이전 membership revision, 현재 모든 해당 경로의 로컬 생성 revision과 현재 DB 구조를 검증한다. 그룹 수정 이력이 더 진행됐거나 구성 자체가 다르면 안전 중단한다. 두 기기 각각 승인해야 하고 한쪽 승인만으로 완료된 것으로 판단하지 않는다.
- PC는 모바일 그룹 생성 원문을 inbox에 보존하고 해당 UUID의 퇴역 revision만 기록. 모바일은 기존 로컬 그룹을 퇴역시키고 PC 그룹으로 회차를 이동하는 계획을 기존 복구 journal로 적용하며 inbox에는 원래 PC 이벤트를 저장한다. 양쪽 공통 membership은 PC revision, 퇴역 UUID는 모바일 생성 revision으로 수렴한다. 원본/파일/읽기 정보는 삭제하지 않는다. 퇴역 그룹의 별점은 기존 모바일 이력을 보존하고 PC에 별도 퇴역 그룹 키로 기록하며 활성 PC 그룹에 덮어쓰지 않는다. 추가 퇴역 그룹 구조 이벤트는 자동 적용/건너뛰기하지 않는다. A+B vs A+C, 기존 그룹의 병합/분리 경합, 후속 변경이 있는 경합의 일반 해결은 아직 미지원.
- 일반 JSON batch 제한 256 KiB 유지. 동일 이벤트의 중간 분할 없이 단일 structure 이벤트만 최대 512 KiB로 허용하며 그 이상 안전 중단. 수신·업로드 재검증 응답 상한도 맞추고 1000개 Drive 목록 페이지 응답 전용 상한을 2 MiB로 보완했다. **양쪽 최신 버전으로 업데이트 후 동기화**; 이전 클라이언트는 대형 이벤트를 거부한다. 전송 규격 필드/DB 마이그레이션 없음. 무제한 크기와 SQLite 대량 실측은 미지원.
- PC smoke에 실제 교차 UUID 승인·중복 적용·퇴역 별점, 양쪽 순수 eligibility 및 대형 이벤트 허용/상한 거부 테스트 추가. 현 로컬 환경은 SDK 및 전체 체크아웃이 없어 컴파일·Spotless·실기기 검증 불가. CI 및 기기 시험은 별도로 확인한다.
- 남은 범위: 서로 다른 원본 소속/병합 구조의 범용 수동 복구 및 수렴 프로토콜, 양쪽 durable ACK 및 복구 가능한 checkpoint 기반 이력 정리, 512 KiB 초과 연결 요소와 대량 데이터·오프라인·중단 재개 실측. 기존 이력/파일은 자동 삭제하지 않는다.

### 19-1. ATKO #201 회귀 테스트 보완
- PC #62 CI 성공 확인. ATKO #201 APK 컴파일 및 Spotless 성공, JVM 28개 중 1개 실패 (sameSetConcurrentMergeCanUsePcUuidButOverlapCannot).
- 신규 테스트의 base snapshot에 membership은 있었으나 original 섹션이 비어 있어 planGroupStructure의 기존 공유 원본 등록 검증에서 거부되는 문제. fixture에 세 원본 및 단편 기본값을 추가하고, 원본 누락 시 의도대로 거부되는 검사도 추가했다. 운영 동기화 로직이나 검증 조건은 변경하지 않는다. ATKO만 재빌드 요청.

## 20. F-4b 후속: 중첩 신규 병합의 PC 기준 해결 (2026-12-17)

- 직전 ATPC #62 / ATKO #202 CI 성공 확인 (#201은 fixture 필수 original 정보 누락을 수정하여 재빌드). 자동 동기화는 제외하며 실제 장치 검증은 보류.
- 기존 동일 원본 집합의 교차 UUID 충돌에 더해 서로 다른 신규 그룹이 일부 원본을 공유하는 경우(PC A+B, 모바일 A+C)를 지원한다. 양쪽이 명시 승인하면 PC A+B를 유지하고 C는 단편으로 복원한다. 파일/원본/읽기 데이터는 삭제하지 않는다. 단, 실제 local outbox의 신규 group/membership 원문과 현재 revision이 일치하고, 공통 원본의 이전 revision이 일치하며, 상대 전용 원본이 아직 standalone이고 그 이전 membership revision이 정확히 일치할 경우만 허용한다. 여러 그룹에 걸친 복합 경합, 기존 그룹 추가·분리·삭제 경합 및 후속 구조 변경은 차단한다.
- 양쪽 충돌 메시지에서 PC 기준 구조와 단편 복원 대상을 표시. 모바일의 기존 복구 journal로 단편 복원 및 PC 그룹 적용을 한 단위로 처리하고 원래 incoming 원문을 inbox에 저장한다. PC는 구조를 그대로 두고 퇴역 UUID 및 복원된 모바일 전용 멤버십에 모바일 생성 revision을 기록한다. 공통/PC 전용 멤버십은 PC 생성 revision, 모바일 전용 단편은 모바일 생성 revision으로 맞춘다.
- PC의 복원 대상 단편 사용자 이름·별칭은 명시 null을 포함한 일반 metadata patch 두 건으로 outbox에 원자적으로 보존한다(기존 필드별 LWW 유지). 추가 전송 대기를 PC 상태에 표시하며 **양쪽 승인 → PC 다시 동기화 → ATKO 다시 동기화**해야 이름까지 반영된다. 이후 더 최신 수정은 기존 LWW 대상이고, 그사이 재병합 등 구조 변경이 있으면 안전 중단될 수 있다. 한쪽만 승인하면 양쪽 수렴을 보장하지 않는다.
- PC smoke에 일부 중첩 승인/중복 수신/단편 이름 복원 저널, Android 순수 테스트에 동일·중첩·분리 집합 및 revision 불일치, 단편 복원 후 구조 및 revision 검증을 추가했다. 전체 SDK/체크아웃이 없는 현 환경에서 CI 외 컴파일과 기기 검증은 미실시.
- 남은 작업: 기존 그룹의 병합·분리·삭제 등 복합 경합과 범용 수동 복구, durable ACK와 복구 가능한 checkpoint 기반 장기 이력 압축, 최종 안정화 및 실제 기기 테스트. Drive 이력은 자동 삭제하지 않는다.

## 21. F-4b 후속: 기존 단일 그룹의 비파괴 구조 경합 (2026-12-17)

- 직전 ATPC #63 / ATKO #203 CI 성공 확인. 자동 동기화 제외, 실기기 검증 보류.
- 동일 기존 그룹 UUID에서 회차 추가·분리(전체 병합 해제 포함)·대표/순서/이름 변경이 경합한 경우 PC 우선 명시 승인을 지원한다. 두 불변 이벤트에서 이전 회차 구성을 역산하여 동일 집합 및 그룹 expected revision 일치를 검증하고, 로컬 최신 실제 outbox/현재 경로 revision 일치, 겹치는 membership expected 일치 및 상대 전용 membership 현재 상태/revision 일치를 요구한다. 서재에서 원본을 제거하는 membership removed 및 여러 그룹 UUID가 포함된 구조 이벤트는 이 경로에서 거부한다.
- PC는 현재 구조를 유지하고 상대 전용 membership의 revision만 상대 이벤트로 갱신하며, 모바일은 PC 그룹 descriptor와 회원 변경 + 로컬 전용 변경의 역변환을 기존 복구 journal로 원자 적용한다. 실제 수신 원문은 inbox에 보존하고 PC 변경 경로는 PC revision, 모바일 전용 경로는 모바일 revision으로 수렴한다. 실제 원본 파일은 삭제하지 않는다. 이미 같은 단편 membership이면 로컬 사용자 이름을 불필요하게 초기화하지 않는다. PC의 모바일 전용 단편 이름 복원 patch는 outbox에 기록되므로 필요 시 PC와 모바일 추가 수동 동기화 요구.
- 양쪽 순수 regression/PC smoke에 그룹 해제 vs 회차 추가, 대표 변경 vs 회차 추가, revision 불일치, 원본 삭제 충돌 거부를 추가했다. 로컬 전체 SDK/Gradle 환경 부재로 실제 CI 결과 및 실기기 검증은 별도 확인한다.
- 남은 범위: 여러 그룹 재편과 서재 원본 삭제·후속 경합의 일반 수동 복구 (자동 건너뛰기 금지), 양쪽 durable ACK와 복구 가능한 checkpoint 기반 이력 정리, 대량 운용/최종 안정화 및 실기기 시험. Drive 이력 자동 삭제 없음.

### 21-1. ATKO #204 빌드 수정
- ATPC #64 CI 성공 확인. ATKO #204는 APK 컴파일 이전 `:app:spotlessKotlinApply` 단계에서 실패했다. `AtoonSyncJournal.kt:367`의 ktlint `mixed-condition-operators` 오류로, 기존 논리의 AND 하위 조건에 괄호만 추가했다. 동기화 동작 및 검증 조건 변경 없음. ATKO만 재빌드 요청하며 APK/JVM 테스트 결과는 새 CI에서 확인한다.

## 22. 잔여 개발 일괄 마감 (2026-12-17, 1/2차수)

- ATPC #64 / ATKO #205 CI 성공 확인. 사용자 요청에 따라 개발 차수를 추가 세분화하지 않고 이번 기능 마감과 다음 최종 점검으로 종료한다. 자동 동기화 제외.
- F-4b: 기존 승인 기반 단일 그룹/교차 UUID/중첩 병합 해결 유지. 복수 그룹 재편·원본 삭제 경합·후속 이력이 복합된 예외의 범용 강제 수렴은 범위 밖으로 확정(안전 중단, 안내 강화). 이벤트를 임의 건너뛰거나 상대 데이터 또는 실제 ZIP/이미지를 삭제하지 않는다. 충돌 후 양쪽 데이터를 확인하되 일반 복구가 보장되지는 않는다.
- F-5: 새 receipt JSON은 실제 적용 inbox의 연속 커서만 기록한다. 규격: schemaVersion=1, kind=applied-receipt, namespaceId, source, writerId, peerWriterId, appliedThrough; 파일명 atoon-receipt-v1-{namespace}-{source}-{writer}.json. 기존 immutable event batch와 별도이며 구버전에서 무시된다. 수동 동기화 적용 성공 뒤 고정 파일 생성/갱신 및 재조회 검증, 동일 커서 재업로드 생략, 중복 파일의 최대 유효 커서 선택. 소유권/폴더/양쪽 writer/크기/내용/커서 상한 검증. 상대 receipt 없으면 확인 대기, 있으면 현재 연속 업로드 완료 번호 - 상대 적용 번호로 적용 대기 표시. ACK는 보고용으로만 사용하며 실제 이벤트 전송·적용·삭제의 판단에 사용하지 않는다. 실패 시 재시도 가능, receipt 교환 실패 전에 이미 반영된 데이터는 기존 inbox로 보호한다.
- SQLite의 업로드 완료 커서 조회에 부분 인덱스, inbox의 writer 조회를 PK 범위 검색으로 변경. 기존 sync_state 기준점/불변 원문/수신·송신 이력 및 version cache 유지. 확인 이력은 기기별 작은 요약 JSON으로 집약하되 **기존 이벤트 원문의 물리 압축/삭제 및 체크포인트 기반 재생 생략은 실기기 검증 없는 상태에서 도입하지 않는다**. 현재 50,000 항목/100페이지/512 KiB 단일 구조 이벤트 안전 상한 유지; 상한 초과는 중단한다. 대량 실측 및 네트워크 시험 미실시. 무제한 이력 운용을 보장하지 않는다.
- PC startup smoke 및 Android JVM receipt 식별/검증 테스트 추가. 로컬 SQLite 쿼리(빈 큐/부분 ACK/완료/서로 다른 writer/누락 sequence)와 XML 파싱 검증. 전체 SDK/Gradle/.NET 부재로 실제 CI 및 실기기 테스트는 별도 확인.
- 남은 **한 차수**: 전체 소스의 결함/경계/복구 처리 점검, 필요한 오류 수정 및 마지막 CI. 이후 사용자 실기기 테스트 및 발견된 버그 수정만 수행한다. 자동으로 충돌을 강제 해결하거나 기존 Drive 이벤트를 삭제하는 추가 기능 차수는 계획하지 않는다.

## 23. 최종 안정화 및 개발 범위 종료 (2026-12-18, 2/2차수)

- 직전 ATPC #65 / ATKO #206 CI 성공 확인. 최신 소스의 동기화 기준점/저널/outbox/inbox/전송/복구/구조 적용 및 수신 확인 흐름 검토. 이전 로컬 작업 사본과 다른 파일은 실제 최신 브랜치 파일로 다시 검토했다.
- 수정: 수동 동기화 전 서재 outbox의 연속 번호와 next, inbox 적용 커서의 연속성, 별도 transport의 queued/staged 커서가 서재 DB 범위에 맞는지 검증. 독립 DB 복원·손상·이력 누락 발견 시 전송/생성 전에 안전 중단; DB나 Drive를 초기화하지 않는다. staged page의 연속 순서를 확인하여 누락/중복/overflow를 적용 전에 거부한다. receipt 교환 실패 시 이미 변경 데이터가 처리되었을 수 있음을 명확히 안내하며 재동기화 시 기존 inbox를 재사용한다. 인증 만료/취소 처리는 유지.
- 테스트: PC smoke의 transport 재실행·범위 불일치·누락 이벤트 거부, Android JVM의 연속 sequence 및 overflow 검증 추가. 로컬 SQLite 커서/범위 시나리오 및 XML 검증 통과. 전체 프로젝트 SDK/Gradle/.NET 실행 환경 부재로 최종 컴파일/회귀 테스트는 이번 CI 결과 확인 필요.
- 제품 범위 종료 기준: 명시 수동 동기화만, JSON 변경 이력만 공유, 이미지/ZIP/읽기 횟수·진도/다운로드 위치·유무 기기별 독립. 특수 복합 충돌은 안내 및 안전 중단하고 강제 해결/skip/자동 복구를 하지 않는다. 기존 Drive 원문은 보존하며 물리 압축·삭제, 체크포인트로의 이력 대체, 무제한 이력 지원은 이번 개발에서 제외한다. 상한은 기존 유지. 독립 DB 복원 시 자동 복구/모든 손상 탐지 보장 없음.
- **이후 신규 개발 차수를 추가하지 않는다.** 최종 CI 성공 뒤 사용자 실기기 검증 단계로 전환. 설치는 양쪽 최신 성공 artifact로 함께 업데이트하고 기존 namespace/DB 유지. 검증 전 중요한 데이터와 동일 시점의 서재/전송 DB 백업 권장; 개인 Drive JSON은 수정/삭제하지 않는다.
- 실기기 검증 체크리스트: (1) 기존 Drive 인증 및 앱 재실행 (2) 양방향 서재 등록/미다운로드 표시→각 기기에서 다운로드 (3) 제목/회차명/별점/선호 정보 양방향 (4) 병합·분리·대표·정렬·별칭 및 동시 충돌 승인 (5) 목록 삭제 후 파일/읽기 이력 보존 및 재스캔 부활 방지 (6) 네트워크 끊김/재시작/재시도/중복 방지 (7) 상대 적용 대기 건수 및 2500개 이상 대량 환경. 결과에 따라 확인된 버그만 수정. 빌드 성공과 실기기 검증 완료를 구분한다.

## UI 개선 기록 (2026-12-18, 기능 범위 유지)

- 직전 ATPC #66 / ATKO #207 빌드 성공. 사용자 요청에 따라 기존 동기화 기능을 제거하지 않고 UI만 개선. 인증 상태, 운영 연결 코드, 최초 통합 단계 및 다음 조작을 구분하고 PC 전용/모바일 전용/공통 비교 건수를 카드로 표시한다. 처리 중 표시, 마지막 성공 시각, 오류/충돌 및 상대 적용 대기 안내를 유지한다. PC의 메인 화면 구름 버튼 및 모바일 수동 동기화 방식은 유지.
- 동기화 규격, 데이터베이스, 인증 및 동기화 처리 로직 변경 없음. 자동 동기화/실제 ZIP·이미지 전송 추가 없음. 기존 연결 코드 입력 방식과 승인 조건 유지. 기존 기능 개발 종료 범위는 변경하지 않는다. 전체 SDK·Gradle·.NET 미설치 환경이므로 실제 빌드 및 화면 확인은 CI와 실기기에서 수행한다.

## ATPC 목록/상세 UI 개선 및 양쪽 반별점 지원 (2026-12-18)

- ATPC #67 / ATKO #208 배포 파일 확인. 사용자 요청: PC 목록 콤보박스 및 정렬 방향 버튼 정돈, 제목 → 태그 한 줄(말줄임) → 별점 고정 공간. 태그 클릭 시 기존 폴더 내 tag: 정확 일치 검색. 기존 작가 정보는 상세에서 유지. 미평가 라벨 제거. 상세 별점 확대, 좌/우 반별점 선택, 초기화 아이콘, 열기 버튼은 선택 회차 ZIP을 지정 뷰어에서 실행(열람 횟수 기록), 미보유 전체 다운로드 버튼 제거, 이름 수정·분리 회차 우클릭 이동, 회차명 정렬은 표시 별 제외 실제 제목, 보유 표시 개선.
- 사용자 명시 승인으로 ATKO도 반별점 지원: 점수 0.5~5, 0.5단위, null 미평가. PC user_rating 및 Android comic_user/manga_user (DB 12→13) 기존 값 보존 마이그레이션. v1 JSON rating value만 number/multipleOf 0.5로 확장. 기존 정수 이벤트 호환, 다른 JSON 규격·동기화 방식 유지. **반별점 사용 전 양쪽 최신 빌드로 업데이트할 것**. 구버전은 반별점 이벤트를 처리하지 못함. 새 DB를 구버전으로 되돌리지 말 것.
- 기존 별점·반별점 저장, 반별점 이벤트 및 정확 태그 조회 smoke/JVM 회귀 검증 추가. XML/스키마/SQLite 마이그레이션 로컬 검증; 전체 SDK 및 실행 환경 미설치로 CI 및 실기기 검증 별도.

## ATKO 선택형 제목 번역 (2026-12-18)

- 모바일 Atoon에만 Gemini 제목 번역을 추가. 원본 상세 및 서재 작품 상세의 수동 버튼에서 한국어 번역 후보를 요청하고 확인 후 적용. 로마자 일본어도 일본어로 해석하도록 지시한다. 목록 진입/재시작/동기화 시 자동 API 호출 없음. 재번역/원본 복원 가능.
- Atoon 설정에서 개인 Gemini API 키와 모델 ID 설정(기본 gemini-3.5-flash-lite), API 키는 AndroidKeyStore AES-GCM으로 암호화하여 noBackupFilesDir에 저장. 전송은 Google HTTPS에 해당 제목만, API 키 헤더 사용, 자동 재시도/리다이렉트 없음. 무료 프로젝트 사용자가 한도와 과금 상태를 직접 관리해야 한다.
- 번역은 별도 로컬 환경설정에 원본 ID 및 번역 당시 제목과 함께 보존한다. 원본 제목이 달라지면 이전 번역을 적용하지 않는다. 사용자 지정 작품명/회차 별칭과 원본 메타데이터, 실제 DB·파일·동기화 JSON은 변경하지 않는다. 그룹은 현재 그룹 제목의 번역을 요청할 수 있다. 서재 목록·최신목록과 상세 화면에 표시 전용으로 반영. ATPC 변경 및 번역 결과 동기화는 이번 범위 제외.
- 실제 API 호출/Android 기기 시험은 개인 키 입력 후 확인 필요. 전체 Android SDK 및 Gradle 환경 부재로 GitHub Actions에서 빌드를 검증한다.

### ATKO 제목 번역 설정 오류 수정 (2026-12-18)

- ATKO #211 APK 컴파일/CI 성공 후 실기기 설정 저장 실패 보고. 기존 정규식이 신규 API 키에 포함될 수 있는 점뿐 아니라 기본 모델 ID gemini-3.5-flash-lite의 점도 거부하는 것을 확인. API 키는 공백/제어 문자 없는 헤더 안전 ASCII 범위, 모델 ID는 점 포함 허용하되 경로 구분자 등 제외. 저장과 실제 요청에서 동일 모델 검사 적용.
- 키 형식/모델 ID 형식/기기 저장 실패 메시지 분리. AndroidKeyStore 암호화 방식, 기존 번역 데이터와 동기화 범위 유지. 구·신규 키 형식, 기본 모델 및 제어 문자와 경로 삽입 거부 JVM 회귀 테스트 추가. 실제 키의 유효성/모델 권한은 번역 요청 시 Google에서 판정하므로 설정 저장 자체는 인증 성공을 의미하지 않는다.

### 제목 번역 동기화 (2026-12-18)
- 원본 및 사용자 지정 제목은 유지하고, 번역 대상 제목/번역문 쌍을 별도 SQLite 테이블 및 JSON journal data 이벤트 `translation`(put/delete)로 관리한다. 공통 원본 ID 또는 그룹 UUID 기준, 최초 통합 시 누락된 번역을 가져오고 이후 기존 LWW 변경 이력으로 처리한다. 원본 제목이 번역 당시와 다르면 적용하지 않는다.
- ATKO 기존 로컬 번역은 DB 스키마 마이그레이션으로 이관한다. ATPC 작품 목록/상세/검색/제목 정렬에 번역명을 반영하고 작품 우클릭 초기화를 지원한다. 초기화는 다음 수동 동기화에서 상대 기기에 전달한다. Gemini 키/모델 및 이미지/ZIP은 전송하지 않는다. 양쪽 최신 버전 업데이트 후 동기화해야 하며 실기기 검증은 별도 진행한다.



### 수동 동기화 회귀 및 서재 충돌 방어 (2026-12-18)
- 사용자 보고: ATKO #214 서재 화면 NoWhenBranchMatchedException 및 수동 동기화 이상. PC #84와 ATKO #214 빌드 성공 확인, 현장 동기화 오류 상세는 미확인.
- PC MAIN 삭제 판단에서 다른 저장소의 동일 원본까지 검사하여 제거 이벤트 누락 또는 그룹 삭제 차단되던 조건을 MAIN 범위로 수정. 명시적인 제거 이력은 계속 필요하며 외부 폴더의 사본/ZIP은 유지.
- 양쪽에서 같은 단편을 처음 등록한 경우 상대 original put에서 기존 작품 등록 충돌로 멈추던 경로 수정. 로컬 immutable outbox의 해당 standalone 등록 및 현재/기준점 standalone 상태를 증명한 경우 메타데이터 이벤트만 수용, 로컬 정보 유지. 후속 membership 이벤트는 기존 동일 구조 승인/개정 alias 경로로 처리. 다른 구조 충돌은 계속 차단.
- PC 번역 갱신/초기화 시 이전 공유 번역과 정확히 일치하는 HView 캐시 제거 및 재등록 시 기존 공유 번역의 덮어쓰기 방지. 로컬 파일 삭제와 서재 제거 분리 유지. 수동 동기화 진행 중 온라인/다운로드 호스트 상호작용 차단.
- ATKO 일반 서재 LibraryPager는 표시 모드를 한번 읽고 동일 값 기준으로 분기하며 예기치 않은 표시 모드에 기본 그리드 fallback 사용. 크래시의 정확한 재현은 실기기 필요. SQLite/코드 검토와 PC smoke 및 Android JVM fixture 추가. 기존 JSON v1, DB 기준점/outbox/inbox, 파일 개별 다운로드 및 수동 동기화 정책 유지. 실기기 교차 확인 필요.


### 빈 서재 기준점 재설정 오류 (2026-12-19)
- 사용자: 양쪽 작품 전체 제거, 최초 통합 완료 후 기준점 설정에서 양쪽 최초 통합/별점/선호 값 일치 요구 오류. 삭제된 원본의 별점은 로컬 DB에 보존하지만 최초 통합은 활성 원본만 별점을 가져오고 기준점 검사는 전체 별점을 비교하던 불일치 확인.
- 기존 등록 작품/그룹의 별점만 기준점 호환 검사 및 신규 baseline에 포함. 삭제된 작품의 별점은 DB에서 보존하며 새 기준점에서는 송신하지 않음. 나중에 작품 재등록으로 활성화되면 기존 평점은 일반 변경 이력에 포함될 수 있음. 기존 enrolled DB와 송수신 이력을 초기화하지 않음.
- 실제 활성 별점, 병합/서재 등록, 선호 태그·작가 충돌은 계속 차단하며 기준점 불일치 구분 및 최대 8개 키를 표시. 데이터 삭제 또는 강제 덮어쓰기는 하지 않음. PC self-test 및 Android JVM fixture에 빈 서재의 과거 평점/재등록 테스트 추가. 사용자 실제 불일치 원인은 새 진단 결과로 확인 필요.

### 사용자 선택 기반 일반 데이터 충돌 해결 (2026-12-19)
- 별점 동기화 제외 요청 철회: 기존 반별점 및 별점 동기화 유지. 최초 기준점은 원본 등록/그룹 구조가 일치하면 별점·선호 차이 때문에 차단하지 않음. 별점/선호/번역의 동일 값만 공통 기준점에 기록, 한쪽 값은 일반 변경으로 전송, 양쪽 값이 다르면 수동 동기화에서 선택.
- 신규 단일 데이터 및 단일 그룹 put 이벤트에 선택적 seen(상대 적용 완료 seq) 기록. 양쪽이 서로의 변경을 보지 않고 동일 키/필드를 다르게 수정한 경우 PC/모바일/나중에 선택. 별점·선호 태그/작가/색상·번역·원본 메타 필드·단편 사용자 이름/별칭, 동일 그룹의 동일 회차 구성 내 그룹명/순서/대표/별칭 충돌 포함. 취소 시 해당 이벤트 미적용, 선택 시 원본과 파일은 유지하고 선택 결과를 새 immutable 이벤트로 저장/송신. 이미 수신된 후속 선택 이력이 앞선 충돌을 포괄하면 앞선 이벤트의 덮어쓰기를 건너뜀. SQLite 적용/변경 이력/수신 확인은 함께 커밋, Android 구조/메타 복구 계획에도 선택 이력 포함.
- 복합 병합/분리/삭제/서재 등록 충돌은 기존 검증·안전 차단과 기존 제한적 PC 기준 승인 유지. 구 v1 seen 없는 데이터는 기존 시각 비교 정책 유지(인과관계 판별 불가). 새 선택적 필드는 구버전에서 허용되지 않으므로 두 기기 함께 업데이트. 기존 DB/JSON 삭제 및 자동 동기화 없음.
- PC smoke에 충돌 취소/양쪽 선택/인과 적용, Android JVM fixture에 기준점 차이/seen/후속 선택 판별 추가. 양쪽 CI 및 실기기 교차 테스트 필요.

### 기준점 설정 직전 누락 단편 자동 보완 (2026-12-19)
- 사용자 실기기: 양쪽 최초 통합 마커는 이미 존재하나 이후 모바일에서 등록한 단편 1개가 PC에 없어 기준점 설정에서 서재 등록 불일치로 차단됨. 이전 구현은 최초 통합 재적용을 마커로 금지하고 기준점에서 읽기 전용 비교만 했음.
- 수동 기준점 설정 버튼에서 최신 양쪽 스냅샷을 비교해 상대에만 있는 정상 단편을 현재 기기의 서재에 추가 등록. 기존 최초 통합 마커는 유지, 보완 모드는 기준점 설정 전에만 허용. 기존 작품/ZIP/이미지는 삭제하거나 다운로드하지 않음. 신규 등록 원본의 누락 별점·번역도 보완하되 기존 설정 값은 덮어쓰지 않음.
- 등록 후 실제 스냅샷을 다시 캡처/Drive 전송/상대 재비교. 양쪽 등록 및 그룹 구조가 일치하면 같은 버튼에서 기준점 설정 완료. 상대에 누락된 원본은 상대 기기에서 기준점 설정을 실행하면 해당 기기가 가져옴. 양쪽 일치 전에는 잘못된 기준점을 만들지 않고 대기 안내. 양쪽 기준점 설정 전에는 서재 변경 금지 원칙 유지.
- 최초 통합 후 복합 그룹 차이, 불완전 원본/공유 그룹 구성 충돌 및 PC의 삭제 보존 ZIP은 기존 안전 차단 유지. 기설정 DB/이력/JSON 변경 없음. 일반 수동 동기화 충돌 선택 및 반별점 유지.
- PC smoke: 빈 서재 마커 이후 서로 다른 단편 추가, 로컬 값 보존, 미다운로드 등록, 중복 보완/기준점 이후 보완 차단. Android JVM fixture: 양방향 단편 차이/일치 및 그룹·불완전 정보 차단. 실기기 검증은 별도.

### Actions 저장 용량 및 Releases 직접 배포 (2026-12-21)
- 개발 브랜치 유지(ATPC main / ATKO komora-dev), 기존 빌드 및 검사/고정 서명 유지. 설치 파일 Artifact 대신 동일 빌드에서 GitHub Releases에 직접 등록. 최신 개발 배포를 latest로 지정하여 고정 다운로드 URL 제공: https://github.com/shin-kor/Komora/releases/latest/download/Komora.apk
- 현재 기존 최신 배포의 태그/파일을 검증한 후 2026-12-20 UTC 이전 Artifact만 일회성 정리. 커밋, 브랜치, 태그, 워크플로 실행 이력/로그 및 저장소 공개 범위 변경 없음. ATKO 진단 Artifact는 1일 보관, 업로드 실패가 APK 배포 성공을 뒤집지 않음.
- 배포 파일은 최신 5개 성공 버전 유지, 이전 Release의 설치 파일만 정리하고 태그 및 Release 기록 보존. 신규 설치 파일 검증 후에만 이전 파일 삭제. 앱 기능 및 동기화 변경 없음.
