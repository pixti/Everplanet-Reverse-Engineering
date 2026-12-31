/*
 * nmco_shim.c - local nmcogame.dll replacement for the KShim experiment ONLY
 *               (F:\dev\EverPlanet_KShim). Never copy into F:\dev\EverPlanet.
 *
 * Purpose: let the Korean GameClient.exe (build 1842) get past its NMCO (Nexon messenger
 * module) initialization and login step so it continues to the localhost login server.
 * It does NOT talk to any network, start processes or touch the registry.
 * Every call, argument, request payload and reply is appended to nmco_shim.log next to the DLL.
 *
 * ABI (static analysis, analysis/reports/k-nmco-callmap.md; dynamic check, analysis/kshim/verify-1.md):
 *   exe resolves ONLY these 5 names with GetProcAddress, all __cdecl:
 *     BOOL NMCO_CallNMFunc(UINT32 code, BYTE* in, BYTE** out, UINT32* outLen)   (1 = reply present)
 *     void NMCO_MemoryFree(void* p)            (called when *out != exe's own buffer)
 *     BOOL NMCO_SetPatchOption(UINT32)         (original returned 1, observed arg 1)
 *     BOOL NMCO_SetLocale(UINT32)              (original returned 1, observed arg 1)
 *     BOOL NMCO_SetLocaleAndRegion(UINT32, UINT32)
 *   buffers:   frame   = u32 0x001fca34 | u32 L | L bytes | u32 0x008a119e
 *              payload = u32 0x666f0101 (hi16 0x666f, lo byte = version, 2 = other format) | u32 N | N bytes
 *   reply payload (version 1): first int -> CNMFunc+0x24 = value the exe checks, then class fields.
 *   strings: varint length (low 2 bits = size tag 0:1B 1:2B 2:4B 3:5B, value = raw >> 2) + UTF-16LE.
 *
 * Replies (minimal set for the login path; everything else -> FALSE / no reply, logged):
 *   0x2104 SetLocaleFunc      -> 1        (exe: != 0 continues)
 *   0x1111 InitializeFunc     -> 1        (exe: != 0 success)
 *   0x1002 RegisterCallback   -> 1        (exe: != 0 success)
 *   0x1003 ResetCallback      -> 1        (exe ignores)
 *   0x110f LoginAuthFunc      -> 0        (exe: 0 = success, 20000+n = NmcoErr)
 *   0x2105 GetNexonPassport   -> 1        (version-1 parser reads only the result; passport stays empty)
 *   0x2107 GetNxHWID          -> 1, wstring HWID placeholder (parser: result, wstring max 0x40)
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdio.h>
#include <stdarg.h>
#include <string.h>

#define FRAME_MAGIC   0x001fca34u
#define FRAME_TRAILER 0x008a119eu
#define PAYLOAD_HDR   0x666f0101u
#define SHIM_HWID     L"KSHIM-LOCAL-HWID-0001"

static CRITICAL_SECTION g_lock;
static char g_logPath[MAX_PATH];
static HMODULE g_self;
static volatile LONG g_seq;

/* ---------------------------------------------------------------- logging */
static void logf(const char *fmt, ...)
{
    char line[4096];
    SYSTEMTIME st;
    int n;
    va_list ap;
    GetLocalTime(&st);
    n = _snprintf(line, sizeof line, "%02u:%02u:%02u.%03u [%5lu] ",
                  st.wHour, st.wMinute, st.wSecond, st.wMilliseconds, GetCurrentThreadId());
    va_start(ap, fmt);
    if (n > 0 && n < (int)sizeof line) _vsnprintf(line + n, sizeof line - n - 2, fmt, ap);
    va_end(ap);
    line[sizeof line - 3] = 0;
    strcat(line, "\r\n");
    EnterCriticalSection(&g_lock);
    {
        HANDLE h = CreateFileA(g_logPath, FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL,
                               OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
        if (h != INVALID_HANDLE_VALUE) {
            DWORD w;
            WriteFile(h, line, (DWORD)strlen(line), &w, NULL);
            CloseHandle(h);
        }
    }
    LeaveCriticalSection(&g_lock);
}

static void hex(char *dst, size_t cap, const BYTE *p, UINT32 n)
{
    static const char H[] = "0123456789abcdef";
    size_t o = 0;
    UINT32 i;
    for (i = 0; i < n && o + 3 < cap; i++) { dst[o++] = H[p[i] >> 4]; dst[o++] = H[p[i] & 15]; }
    if (i < n && o + 4 < cap) { dst[o++] = '.'; dst[o++] = '.'; dst[o++] = '.'; }
    dst[o] = 0;
}

/* ---------------------------------------------------------------- payload reader (logging only) */
typedef struct { const BYTE *p; UINT32 n, pos; int ok; } Rd;

static UINT32 rd_u32(Rd *r)
{
    UINT32 v;
    if (!r->ok || r->pos + 4 > r->n) { r->ok = 0; return 0; }
    memcpy(&v, r->p + r->pos, 4);
    r->pos += 4;
    return v;
}

/* varint length used by the stream: low 2 bits pick the field width, value = raw >> 2 */
static UINT32 rd_len(Rd *r)
{
    BYTE tag;
    if (!r->ok || r->pos + 1 > r->n) { r->ok = 0; return 0; }
    tag = r->p[r->pos] & 3;
    if (tag == 0) { UINT32 v = r->p[r->pos]; r->pos += 1; return v >> 2; }
    if (tag == 1) { UINT16 v; if (r->pos + 2 > r->n) { r->ok = 0; return 0; } memcpy(&v, r->p + r->pos, 2); r->pos += 2; return (UINT32)v >> 2; }
    if (tag == 2) { UINT32 v = rd_u32(r); return v >> 2; }
    r->ok = 0; return 0; /* tag 3 (5-byte) not expected in the login path; log and bail */
}

/* read a UTF-16LE string of 'chars' code units into an ASCII summary for the log */
static void rd_wstr_log(Rd *r, char *out, size_t cap)
{
    UINT32 chars = rd_len(r), i, o = 0;
    if (!r->ok) { out[0] = 0; return; }
    for (i = 0; i < chars && o + 1 < cap; i++) {
        UINT16 c;
        if (r->pos + 2 > r->n) { r->ok = 0; break; }
        memcpy(&c, r->p + r->pos, 2); r->pos += 2;
        out[o++] = (c >= 0x20 && c < 0x7f) ? (char)c : '.';
    }
    out[o] = 0;
}

/* ---------------------------------------------------------------- payload writer */
typedef struct { BYTE *p; UINT32 cap, pos; } Wr;

static void wr_u32(Wr *w, UINT32 v)
{
    if (w->pos + 4 <= w->cap) { memcpy(w->p + w->pos, &v, 4); }
    w->pos += 4;
}

static void wr_len(Wr *w, UINT32 chars)
{
    /* mirror the reader: emit the smallest field that fits (value << 2 | tag) */
    if (chars < 0x40) { if (w->pos < w->cap) w->p[w->pos] = (BYTE)((chars << 2) | 0); w->pos += 1; }
    else if (chars < 0x4000) { UINT16 v = (UINT16)((chars << 2) | 1); if (w->pos + 2 <= w->cap) memcpy(w->p + w->pos, &v, 2); w->pos += 2; }
    else { UINT32 v = (chars << 2) | 2; wr_u32(w, v); }
}

static void wr_wstr(Wr *w, const wchar_t *s)
{
    UINT32 n = (UINT32)wcslen(s), i;
    wr_len(w, n);
    for (i = 0; i < n; i++) { if (w->pos + 2 <= w->cap) { UINT16 c = (UINT16)s[i]; memcpy(w->p + w->pos, &c, 2); } w->pos += 2; }
}

/*
 * Build a version-1 reply frame:  0x1fca34 | L | (0x666f0101 | N | body) | 0x8a119e
 * 'firstInt' becomes CNMFunc+0x24 (the value the exe tests). Optional trailing wstring.
 * Returns a heap block the exe will hand back to NMCO_MemoryFree.
 */
static BYTE *build_reply(UINT32 firstInt, const wchar_t *optStr, UINT32 *outLen)
{
    BYTE payload[0x1000];
    Wr w; UINT32 N, total; BYTE *buf;
    w.p = payload; w.cap = sizeof payload; w.pos = 8; /* leave room for hdr+len */
    wr_u32(&w, firstInt);
    if (optStr) wr_wstr(&w, optStr);
    N = w.pos - 8;
    { UINT32 hdr = PAYLOAD_HDR; memcpy(payload, &hdr, 4); memcpy(payload + 4, &N, 4); }
    total = 8 + (8 + N) + 4;
    buf = (BYTE *)HeapAlloc(GetProcessHeap(), 0, total);
    if (!buf) { *outLen = 0; return NULL; }
    { UINT32 m = FRAME_MAGIC, t = FRAME_TRAILER, L = 8 + N;
      memcpy(buf, &m, 4); memcpy(buf + 4, &L, 4);
      memcpy(buf + 8, payload, 8 + N);
      memcpy(buf + 8 + (8 + N), &t, 4); }
    *outLen = total;
    return buf;
}

/* ---------------------------------------------------------------- exports */
__declspec(dllexport) BOOL __cdecl NMCO_CallNMFunc(UINT32 code, BYTE *in, BYTE **out, UINT32 *outLen)
{
    UINT32 bodyLen = 0, hdr = 0;
    char h[160];
    if (in) { Rd r; r.p = in; r.n = 0x40; r.pos = 0; r.ok = 1; hdr = rd_u32(&r); bodyLen = rd_u32(&r);
              hex(h, sizeof h, in + 8, bodyLen < 48 ? bodyLen : 48); }
    else h[0] = 0;
    logf("CallNMFunc code=0x%04x hdr=0x%08x bodyLen=%u in=%s", code, hdr, bodyLen, h);

    switch (code) {
    case 0x2104: /* SetLocaleFunc  -> !=0 continues */
    case 0x1111: /* InitializeFunc -> !=0 success   */
    case 0x1002: /* RegisterCallback */
    case 0x1003: /* ResetCallback    */
        if (out && outLen) { *out = build_reply(1, NULL, outLen); logf("  -> reply firstInt=1 outLen=%u", *outLen); return *out != NULL; }
        return TRUE;
    case 0x110f: /* LoginAuthFunc -> 0 == success (NmcoErr = 20000+n on failure) */
        if (out && outLen) { *out = build_reply(0, NULL, outLen); logf("  -> LoginAuth reply firstInt=0 (success) outLen=%u", *outLen); return *out != NULL; }
        return TRUE;
    case 0x2105: /* GetNexonPassport -> result only (passport buffer stays empty) */
        if (out && outLen) { *out = build_reply(1, NULL, outLen); logf("  -> Passport reply outLen=%u", *outLen); return *out != NULL; }
        return TRUE;
    case 0x2107: /* GetNxHWID -> result + wstring HWID */
        if (out && outLen) { *out = build_reply(1, SHIM_HWID, outLen); logf("  -> HWID reply outLen=%u", *outLen); return *out != NULL; }
        return TRUE;
    default:
        logf("  -> UNHANDLED code 0x%04x: no reply (FALSE)", code);
        if (outLen) *outLen = 0;
        return FALSE;
    }
}

__declspec(dllexport) void __cdecl NMCO_MemoryFree(void *p)
{
    logf("MemoryFree %p", p);
    if (p) HeapFree(GetProcessHeap(), 0, p);
}

__declspec(dllexport) BOOL __cdecl NMCO_SetPatchOption(UINT32 a) { logf("SetPatchOption(%u)", a); return TRUE; }
__declspec(dllexport) BOOL __cdecl NMCO_SetLocale(UINT32 a) { logf("SetLocale(%u)", a); return TRUE; }
__declspec(dllexport) BOOL __cdecl NMCO_SetLocaleAndRegion(UINT32 a, UINT32 b) { logf("SetLocaleAndRegion(%u,%u)", a, b); return TRUE; }

/* names resolved by the exe but never called; present so nothing loads a fallback */
__declspec(dllexport) BOOL __cdecl NMCO_SetUseFriendModuleOption(UINT32 a) { logf("SetUseFriendModuleOption(%u)", a); return TRUE; }
__declspec(dllexport) BOOL __cdecl NMCO_SetUseNGMOption(UINT32 a) { logf("SetUseNGMOption(%u)", a); return TRUE; }
__declspec(dllexport) BOOL __cdecl NMCO_SetVersionFileUrl(void *a) { logf("SetVersionFileUrl"); (void)a; return TRUE; }
__declspec(dllexport) BOOL __cdecl NMCO_SetVersionFileUrlA(void *a) { logf("SetVersionFileUrlA"); (void)a; return TRUE; }
__declspec(dllexport) BOOL __cdecl NMCO_SetVersionFileUrlW(void *a) { logf("SetVersionFileUrlW"); (void)a; return TRUE; }

BOOL WINAPI DllMain(HINSTANCE h, DWORD reason, LPVOID res)
{
    (void)res;
    if (reason == DLL_PROCESS_ATTACH) {
        char dir[MAX_PATH]; DWORD n;
        g_self = h;
        DisableThreadLibraryCalls(h);
        InitializeCriticalSection(&g_lock);
        n = GetModuleFileNameA(h, dir, sizeof dir);
        if (n > 0 && n < sizeof dir) {
            char *slash = strrchr(dir, '\\');
            if (slash) *(slash + 1) = 0; else dir[0] = 0;
        } else dir[0] = 0;
        _snprintf(g_logPath, sizeof g_logPath, "%snmco_shim.log", dir);
        g_logPath[sizeof g_logPath - 1] = 0;
        logf("==== nmco_shim attached (pid %lu) ====", GetCurrentProcessId());
    } else if (reason == DLL_PROCESS_DETACH) {
        logf("==== nmco_shim detach ====");
        DeleteCriticalSection(&g_lock);
    }
    return TRUE;
}