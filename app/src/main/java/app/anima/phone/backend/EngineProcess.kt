package app.anima.phone.backend

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.channels.Channel

/**
 * 단발 실행 NPU 엔진(runner/engine.cpp) 프로세스 하나.
 * 8GB 저메모리 오프로드 모드에서 그림 한 장을 그리고 즉시 OS에 메모리를 반환한다.
 */
internal class EngineProcess(
    libs: File,
    models: File,
    work: File,
    job: File,
    noOffload: Boolean = false,
    private val log: (String) -> Unit,
) {
    val lines = Channel<String>(Channel.UNLIMITED)
    private val process: Process
    @Volatile private var pid = 0

    init {
        // Android 17+에서는 /system/lib64/liblog.so가 /system/lib64/libc++.so를 요구한다.
        // /vendor/lib64를 앞에 두면 구버전 vendor libc++.so가 먼저 잡혀 링커 오류가 나므로 /system/lib64를 먼저 둔다.
        process = ProcessBuilder("$libs/libanima_engine.so", models.path, work.path, job.path).redirectErrorStream(true).apply {
            environment()["LD_LIBRARY_PATH"] = "$libs:/system/lib64:/vendor/lib64"
            environment()["ADSP_LIBRARY_PATH"] = libs.path
            environment()["ANIMA_NO_OFFLOAD"] = if (noOffload) "1" else "0"
        }.start()
        thread(name = "anima-engine") {
            try {
                process.inputStream.bufferedReader().forEachLine {
                    if (it.startsWith("@pid ")) pid = it.substring(5).toInt()
                    log(it)
                    lines.trySend(it)
                }
            } catch (_: IOException) {
                // 강제로 끝낼 때 스트림이 먼저 닫힌다
            }
            log("exit ${process.waitFor()}")
            lines.close()
        }
    }

    /** 아직 돌고 있으면 취소하고, 끝날 때까지 기다린다. 대답이 없으면 강제로 끝낸다. */
    fun stop() {
        try {
            process.outputStream.run { write("cancel\n".toByteArray()); flush() }
        } catch (_: IOException) {
            // 이미 끝났다
        }
        if (process.waitFor(10, TimeUnit.SECONDS)) return
        // Process.destroyForcibly는 안드로이드에서 SIGTERM이라 멈춘 엔진에는 듣지 않고, 읽는 중인 출력을 닫으려다 같이 멈춘다(폰에서 확인)
        if (pid > 0) android.os.Process.killProcess(pid) else process.destroy()
        process.waitFor(2, TimeUnit.SECONDS)
    }
}

/**
 * 12GB+ RAM 기기(Galaxy S26 Ultra / Fold 8 등)용 상주 무오프로드 NPU 엔진 데몬.
 * 512²·1024² 공유 컨텍스트, 텍스트 인코더, NPU VAE를 메모리에 유지해 연속 생성 시 재로딩과 중간 스왑을 없앤다.
 */
internal class EngineDaemon(
    libs: File,
    models: File,
    work: File,
    private val fallbackLog: (String) -> Unit,
) {
    val lines = Channel<String>(Channel.UNLIMITED)
    private val process: Process
    @Volatile private var pid = 0
    @Volatile var onLine: (String) -> Unit = fallbackLog

    init {
        process = ProcessBuilder("$libs/libanima_engine.so", models.path, work.path, "--daemon").redirectErrorStream(true).apply {
            environment()["LD_LIBRARY_PATH"] = "$libs:/system/lib64:/vendor/lib64"
            environment()["ADSP_LIBRARY_PATH"] = libs.path
            environment()["ANIMA_NO_OFFLOAD"] = "1"
        }.start()
        thread(name = "anima-daemon") {
            try {
                process.inputStream.bufferedReader().forEachLine {
                    if (it.startsWith("@pid ")) pid = it.substring(5).toInt()
                    onLine(it)
                    lines.trySend(it)
                }
            } catch (_: IOException) {
                // 종료 시 스트림 닫힘
            }
            val code = process.waitFor()
            onLine("daemon exit $code")
            lines.close()
        }
    }

    val isAlive: Boolean get() = process.isAlive

    @Synchronized
    fun sendCommand(cmd: String): Boolean = try {
        process.outputStream.run { write("$cmd\n".toByteArray()); flush() }
        true
    } catch (_: IOException) {
        false
    }

    fun sendRun(job: File): Boolean = sendCommand("run ${job.path}")
    fun sendCancel(): Boolean = sendCommand("cancel")
    fun sendUnload(): Boolean = sendCommand("unload")

    fun stop() {
        sendCommand("quit")
        if (process.waitFor(4, TimeUnit.SECONDS)) return
        if (pid > 0) android.os.Process.killProcess(pid) else process.destroy()
        process.waitFor(2, TimeUnit.SECONDS)
    }
}
