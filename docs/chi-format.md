# .chi / aaa.pk / S-container 포맷 분석 (TASK-CHI)

Date: 2026-09-27
Status: **CONFIRMED** (원본 함수 Unicorn 에뮬레이션 결과와 Python 재구현 일치, 체크섬 검증 통과)

분석 기준 바이너리: 태국 `EverPlanet_Free_Server/GameClient.exe` (패커 없음, ImageBase 0x400000).
키 테이블(4×256 dword @0xd18e98)은 한국 `GameClient_DP.exe`에도 바이트 단위로 동일하게 존재함 (CONFIRMED).
한국 공식 `Data/`의 .chi 파일을 이 도구로 복호화 → 체크섬 검증 통과 (CONFIRMED).

## 1. 관련 함수 (태국 GameClient.exe VA)

| VA | 역할 |
|---|---|
| 0xaf38e0 | 스트림 복호 `decrypt(dst, src, len, key)` |
| 0xaf34f0 | 체크섬 (eax=buf, arg=len) |
| 0xaf33f0 | 64바이트 XOR 패드 복호 (eax=key) |
| 0xaf3000 / 0xaf30a0 / 0xaf2ac0 | QuickLZ(1.4 계열, level3 opcode + RLE) 해제 / 크기 / 코어 |
| 0xae5af0 | 'S' 컨테이너 파서 (aaa.pk, GameClient.pin) |
| 0x484df0, 0x830dad | `Data/aaa.pk` 마운트 |
| 0xaf67bd | `ChiFroup` XML 요소 → fileName/key/dataHash/mediaSize |
| 0xaffc10 | .chi 열기 (헤더/엔트리 테이블) |
| 0xb00070 | 엔트리 읽기 (flags 처리) |
| 0xafd620 | the::ChiFile ctor (파일 키 계산) |
| 0xafdad0 | the::ChiFile5 ctor (head+tail 분할 파일) |
| 0xafe470 | 이름+타입으로 파일 검색 |
| 0xae91e0 | 문자열 해시 |
| RTTI vtables | ChiFile 0xd8dcfc, ChiFile5 0xd8ddb4, ChiFroup 0xd8dd6c, PackFroup 0xd8d660 |

## 2. 암호 프리미티브

- **decrypt(key)**: dword 단위. `ks(k)=T0[k&ff]^T1[k>>8&ff]^T2[k>>16&ff]^T3[k>>24]`,
  `p[i] = c[i] ^ ks(key+i) ^ acc; acc += p[i]` (acc 초기값 0). 남는 1~3바이트는 `ks(key+n)`와 `acc`의 바이트로 XOR.
- **checksum**: 64바이트 블록 합을 XOR 누적 + 나머지 합 (tools/epcrypt.py `checksum`), 0이면 1로 취급.
- **xor_pad(key)**: `K0 = key ^ 0x8473fbc1`, `Ki = K(i-1) - 0x7b8c043f` (16개) → 64바이트 반복 XOR.
- **QuickLZ**: 헤더 flag bit0=압축, bit1=9바이트 헤더(u32 comp, u32 raw).

## 3. 'S' 컨테이너 (aaa.pk 는 앞에 u32 길이 추가)

```
'S' | u8 flags (bit0=QuickLZ, bit1=encrypted) | u32 hash | [u32 key] | payload
```
aaa.pk: `u32 len` + S(flags=3). 복호 결과는 **바이너리 XML** (§5).
GameClient.pin: `"PIN1" u32 len` + S(flags=3) — 동일 방식으로 풀릴 것으로 LIKELY (미검증).

## 4. .chi 아카이브

```
0x000 wchar[32] "Ch layer spec 1.2"
0x040 wchar[32] "Andromeda Express!"
0x080 128B 헤더 = decrypt(ChiFroup.key)
      [0] checksum(hdr[4:0x80])  [1] version 0x10002  [2] nEntries  [3] entKeyXor  [4] fileId(=pk_XXXXXXXX)
0x100 엔트리 32B × n, entry i = decrypt((entKeyXor ^ key) + i)
      [0] id  [1] sector(×256)  [2] storedSize  [3] rawSize  [4] flags  [5] checksum  [6..7] 0
      flags: 4 = xor_pad(fileKey용 키), 2 = QuickLZ, 1 = checksum 검증
```
- id `0xffffffff` = 디렉터리, xor 키 = `ChiFroup.key + 0x2593a9f1`
  `u32 0, u32 n, n × { wstr name\0, char[4] type, u32 kind, u32 id, u32 size }`
- 파일 키 (kind 3~6): `(strhash(name) ^ u32(type)) + ChiFroup.key - 0x756de654`, `strhash: h = h*0x1003f + wchar (0이면 1)`
- kind 5 (ChiFile5): 앞 0x100 바이트 = entry id, 나머지 = entry id+1 (키 0) — CONFIRMED (PNG/OGG/WAV/JPG 매직 정상)
- kind 0 = 평문, 1 = QuickLZ, 3 = xor+체크섬(+qlz), 4/6 = 키 사용
- 전체 결과: 334개 아카이브 / 57,621 파일, 오류 0 (`analysis/chi/official-files.tsv`)
- type (저장은 뒤집힌 fourcc → 추출 시 원래 확장자로 저장):
  gnp→png 18363, sx→xs(XDICSCENE) 12280, ava 10640, sdd→dds 6522, lmb→bml(바이너리 XML) 6196, van→nav 1836,
  vaw→wav 792, yms→smy(XDICSUMMARY) 447, nrt→trn(XDICTERN) 447, ggo→ogg 48, **bttd→dttb 23 (GameDb 테이블)**,
  iva→avi, gpj→jpg, xf→fx, iat→tai, ftt→ttf, tesu→uset, hsv/hsp→vsh/psh(셰이더), aul→lua

## 5-1. bml 노드 타입
type 1 = element, 3 = comment(str), 8 = text(str). GameDb 70개 전부 XML 변환 성공.

## 5-2. DTTB (GameDb/@kr/*Table.dttb)
`"DTTB" u32 size` + QuickLZ 블록(flags=3). 해제 결과 = `u32 count` + 레코드(`u32 len | u8[K] mask | u32 id | 필드`).
**23개 테이블 전 레코드 디코딩 완료 (CONFIRMED)** — `analysis/reports/dttb-schema.md` §1, §8, 도구 `tools/dttb_emu.py`.
GameDb 아카이브 = `pk_24460834.chi` → `extracted/official/GameDb/@kr/` (MapDb.bml.xml 등 한국어 데이터 확인)

## 5-3. 인덱스 flags = 0 인 항목과 DTTB 저장 형식 (2026-09-30 검증, `tools/dttb_flags_check.py` → `analysis/catalog/dttb-flags-check.json`)
커뮤니티 제보 "flags 0 인 dttb 는 본문 암호화·체크섬 없이 압축만" 을 K/T1/T2 전 아카이브로 대조. **성립하는 부분만** 기록.
- **디렉터리 kind 0 ↔ 인덱스 flags 0** 이 모든 파일에서 1:1 (K 25,680 / T1 25,527 / T2 25,410). kind 1 ↔ flags 2 (QuickLZ), kind 3 ↔ flags 5 (xor_pad + 체크섬), kind 4·5 ↔ flags 4 (xor_pad). DTTB 전용이 아님 — ava, sx, van, nrt(trn), yms(smy), iva(avi), xel 도 kind 0.
- **DTTB 는 전부 kind 0 / flags 0** (K 23, T1 96, T2 24): storedSize == rawSize, 인덱스 체크섬 칸 = 0, 저장 바이트 = chi.py `read_file()` 결과 = 기존 추출 파일 (T1 의 1 개 차이는 런처 패치된 BuffTable). → **CHI 계층에서는 복호·압축 해제·체크섬 검사 모두 없음** (CONFIRMED).
- 압축은 CHI 가 아니라 **DTTB 본문 안의 QuickLZ**: `"DTTB" | u32 n | QuickLZ 블록`. **u32 n = 파일 길이 − 8 (QuickLZ 블록 길이)** 이며 해제 후 크기가 아님 (143/143, §5-2 의 "size" 를 이렇게 정정). 해제 후 `u32 count` + 레코드 걷기가 정확히 끝에서 끝남 143/143.
- QuickLZ 헤더 바이트: K 0x3 ×21 · 0x1 ×2, T2 0x3 ×21 · 0x1 ×3, T1 0x3 ×35 · 0x1 ×9 · **0x2 ×52** — bit0 = 0 (0x2) 은 **비압축 저장** (T1 전용 GameDb/@jp·@kr·@us 아카이브 51 개 + 런처 패치된 @th/BuffTable). 즉 "압축만" 은 원본 DTTB 에 대해서만 성립.
- 단, CHI 헤더·인덱스·디렉터리는 여전히 ChiFroup 키 (aaa.pk) 로 암호화 → 파일 위치를 찾는 단계는 필요.
- **확대 해석 금지**: flags = 0 은 "그 항목의 본문 바이트에 CHI 계층의 xor_pad / QuickLZ / 체크섬이 적용되지 않는다" 는 뜻일 뿐, 그 CHI 항목·아카이브 전체가 암호화되지 않았다는 뜻이 아님 (인덱스 항목 자체도 `decrypt((entKeyXor ^ key) + i)` 로 암호화되어 있음).

## 5. 바이너리 XML (aaa.pk)

```
node := u8 type(=1) str tag u32 nAttr (str name, str value)* u32 nChild node*
str  := i32 n; n>0 → UTF-16 n글자(문자열 테이블에 추가), 0 → "", n<0 → table[-n-1]
```
aaa.pk → `<PackFroup name="EverPlanet">` 트리, `ChiFroup` 334개 = 한국 Data의 .chi 334개와 일치.

## 6. 도구

| 파일 | 설명 |
|---|---|
| tools/epcrypt.py | decrypt / checksum / xor_pad / QuickLZ / S 컨테이너 / 바이너리 XML |
| tools/chi.py | `index` (aaa.pk→XML), `list`, `extract` |
| tools/chi_keytab.bin | 태국 exe 0xd18e98에서 추출한 4KB 키 테이블 |
| tools/disasm.py | capstone 정적 분석: dis / func / xref / str |
| tools/pe_strings.py | ASCII/UTF-16 문자열 + VA 검색 |
| tools/rtti.py | MSVC RTTI → vtable/메서드 목록 |
| tools/emu.py | Unicorn으로 exe 내부 함수 단독 실행 (재구현 검증용) |

## 7. 미확인 / 다음

- [x] 334개 전체 목록 (오류 0)
- [x] ChiFile5 실데이터 검증
- [x] 전체 추출 (57,621 파일, 오류 0)
- [x] DTTB 레코드 구조 분석 + 23개 테이블 전체 필드 디코딩 (`analysis/dttb-json`, `analysis/dttb-csv/ids.tsv`)
- [ ] `lmb`, `ava`, `van` 등 내부 포맷 분석 (아이템/NPC/퀘스트 데이터 위치 찾기)
- [x] GameClient.pin 복호 (3종)
- [x] 동적 디버깅 도구 (tools/ftrace.py, tools/callgraph.py) — 사용자 목표 2
