package com.photorenamer.desktop.shell

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.PointerByReference
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

/**
 * 윈도우의 바로 가기 파일(.lnk)을 만들고 읽는다. 윈도우가 주는 기능(IShellLinkW)을 그대로 불러서,
 * 경로에 한글이 있어도(사용자 이름, 폴더 이름, 바로 가기 이름) 깨지지 않는다. 윈도우에서만 쓸 수 있다.
 */
object ShellLinks {
    private val CLSID_SHELL_LINK = Guid.CLSID("{00021401-0000-0000-C000-000000000046}")
    private val IID_SHELL_LINK_W = Guid.IID("{000214F9-0000-0000-C000-000000000046}")
    private val IID_PERSIST_FILE = Guid.IID("{0000010B-0000-0000-C000-000000000046}")

    // 윈도우가 정해 둔 기능 번호(인터페이스 안의 순서).
    private const val LINK_GET_PATH = 3
    private const val LINK_SET_DESCRIPTION = 7
    private const val LINK_SET_WORKING_DIRECTORY = 9
    private const val LINK_SET_PATH = 20
    private const val FILE_LOAD = 5
    private const val FILE_SAVE = 6

    private const val MAX_CHARS = 1024
    private const val STGM_READ = 0
    private const val RAW_PATH = 0x4
    private const val TIMEOUT_MS = 15_000L

    /** [link] 자리에 [target]을 가리키는 바로 가기를 만든다. 이미 있으면 고쳐 쓴다. 만들지 못하면 예외. */
    fun create(link: Path, target: Path) = onComThread {
        withShellLink { shellLink, file ->
            val exe = target.toAbsolutePath()
            shellLink.call(LINK_SET_PATH, WString(exe.toString()))
            exe.parent?.let { shellLink.call(LINK_SET_WORKING_DIRECTORY, WString(it.toString())) }
            shellLink.call(LINK_SET_DESCRIPTION, WString("사진 이름 정리"))
            file.call(FILE_SAVE, WString(link.toAbsolutePath().toString()), WinDef.BOOL(true))
        }
    }

    /** 바로 가기 [link]가 가리키는 곳. 읽을 수 없으면 null. */
    fun targetOf(link: Path): String? = try {
        onComThread {
            withShellLink { shellLink, file ->
                file.call(FILE_LOAD, WString(link.toAbsolutePath().toString()), WinDef.DWORD(STGM_READ.toLong()))
                val buffer = Memory(MAX_CHARS * 2L)
                buffer.clear()
                shellLink.call(LINK_GET_PATH, buffer, MAX_CHARS, Pointer.NULL, WinDef.DWORD(RAW_PATH.toLong()))
                buffer.getWideString(0).ifEmpty { null }
            }
        }
    } catch (e: Exception) {
        null
    }

    private class Com(pointer: Pointer) : Unknown(pointer) {
        /** 기능을 부르고, 실패했다고 답하면 예외를 던진다. */
        fun call(slot: Int, vararg args: Any?) {
            val hr = _invokeNativeObject(slot, arrayOf(this.pointer, *args), HRESULT::class.java) as HRESULT
            COMUtils.checkRC(hr)
        }
    }

    private fun <T> withShellLink(block: (shellLink: Com, file: Com) -> T): T {
        val made = PointerByReference()
        COMUtils.checkRC(Ole32.INSTANCE.CoCreateInstance(CLSID_SHELL_LINK, null, WTypes.CLSCTX_INPROC_SERVER, IID_SHELL_LINK_W, made))
        val shellLink = Com(made.value)
        try {
            val asFile = PointerByReference()
            COMUtils.checkRC(shellLink.QueryInterface(Guid.REFIID(IID_PERSIST_FILE), asFile))
            val file = Com(asFile.value)
            try {
                return block(shellLink, file)
            } finally {
                file.Release()
            }
        } finally {
            shellLink.Release()
        }
    }

    /**
     * 이 일만 하는 스레드를 잠깐 만들어 거기서 윈도우 기능을 켜고 끈다.
     * 화면을 그리는 스레드가 이미 켜 둔 상태(끌어다 놓기 등에 쓰인다)를 건드리지 않기 위해서다.
     */
    private fun <T> onComThread(block: () -> T): T {
        val result = AtomicReference<Result<T>>()
        val thread = Thread({
            result.set(
                runCatching {
                    COMUtils.checkRC(Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_APARTMENTTHREADED))
                    try {
                        block()
                    } finally {
                        Ole32.INSTANCE.CoUninitialize()
                    }
                },
            )
        }, "shell-link")
        thread.isDaemon = true
        thread.start()
        thread.join(TIMEOUT_MS)
        return (result.get() ?: error("윈도우가 답하지 않음")).getOrThrow()
    }
}
