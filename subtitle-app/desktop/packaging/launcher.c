/*
 * SubtitleMaker.exe — 자막 만들기(Windows) 실행기.
 *
 * 같은 폴더의 runtime\bin\javaw.exe로 app\*.jar를 실행한다. 작업 폴더를 프로그램 폴더로 정해 두므로
 * 한글 등 유니코드 경로를 명령줄에 넣지 않는다(프로그램은 작업 폴더에서 ffmpeg 폴더를 찾는다).
 * 시작하자마자 끝나 버리면 원인을 볼 수 있는 방법을 알려 준다.
 *
 * 빌드: zig cc -target x86_64-windows-gnu -O2 -Wl,--subsystem,windows launcher.c launcher.rc -o SubtitleMaker.exe
 */
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <wchar.h>

#define TITLE L"자막 만들기"
#define BIG 32768

static void tell(const wchar_t *text) { MessageBoxW(NULL, text, TITLE, MB_OK | MB_ICONERROR); }

int WINAPI WinMain(HINSTANCE inst, HINSTANCE prev, LPSTR cmd, int show) {
    static wchar_t dir[BIG], java[BIG], jars[BIG], message[BIG];
    (void)inst; (void)prev; (void)cmd; (void)show;

    DWORD n = GetModuleFileNameW(NULL, dir, BIG);
    if (n == 0 || n >= BIG) {
        tell(L"프로그램 위치를 알 수 없어요.");
        return 1;
    }
    wchar_t *slash = wcsrchr(dir, L'\\');
    if (slash) *slash = 0;

    swprintf(java, BIG, L"%ls\\runtime\\bin\\javaw.exe", dir);
    swprintf(jars, BIG, L"%ls\\app", dir);
    if (GetFileAttributesW(java) == INVALID_FILE_ATTRIBUTES || GetFileAttributesW(jars) == INVALID_FILE_ATTRIBUTES) {
        swprintf(message, BIG,
                 L"실행에 필요한 파일이 없어요.\n\n"
                 L"압축 파일 안에서 바로 실행하지 말고, 압축을 모두 푼 다음 그 폴더의 SubtitleMaker.exe를 실행해 주세요.\n\n"
                 L"찾은 곳: %ls",
                 dir);
        tell(message);
        return 1;
    }

    wchar_t line[] = L"\"javaw.exe\" --enable-native-access=ALL-UNNAMED "
                     L"-cp \"app\\*\" com.subtitlemaker.desktop.MainKt";
    STARTUPINFOW si;
    PROCESS_INFORMATION pi;
    ZeroMemory(&si, sizeof si);
    si.cb = sizeof si;
    ZeroMemory(&pi, sizeof pi);
    if (!CreateProcessW(java, line, NULL, NULL, FALSE, 0, NULL, dir, &si, &pi)) {
        swprintf(message, BIG, L"프로그램을 시작하지 못했어요. (오류 번호 %lu)\n\n백신 프로그램이 막았는지 확인해 주세요.", GetLastError());
        tell(message);
        return 1;
    }
    CloseHandle(pi.hThread);

    /* 몇 초 안에 오류로 끝나면 알려 준다. 정상이면 창이 떠 있으므로 기다리지 않고 끝낸다. */
    if (WaitForSingleObject(pi.hProcess, 6000) == WAIT_OBJECT_0) {
        DWORD code = 0;
        GetExitCodeProcess(pi.hProcess, &code);
        if (code != 0 && code != 2) { /* 2: 프로그램이 이미 직접 알렸다 */
            swprintf(message, BIG,
                     L"프로그램이 시작하자마자 멈췄어요. (끝 코드 %lu)\n\n"
                     L"같은 폴더의 debug-run.bat을 실행하면 원인이 화면에 나와요. 그 화면을 찍어 보내 주세요.",
                     code);
            tell(message);
        }
    }
    CloseHandle(pi.hProcess);
    return 0;
}
