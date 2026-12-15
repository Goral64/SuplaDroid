package pl.supladroid

import java.io.File

object Shell {
    /** Runs a program from the bootstrap and passes each line of its output to [log]. */
    fun run(paths: Paths, args: List<String>, log: (String) -> Unit, extraEnv: Map<String, String> = emptyMap()): Int {
        val pb = ProcessBuilder(args)
            .directory(paths.home)
            .redirectErrorStream(true)
        pb.environment().clear()
        pb.environment().putAll(paths.environment())
        pb.environment().putAll(extraEnv)
        val process = pb.start()
        process.outputStream.close()
        process.inputStream.bufferedReader().forEachLine(log)
        return process.waitFor()
    }

    fun suplad(paths: Paths, command: String, log: (String) -> Unit, extraEnv: Map<String, String> = emptyMap()): Int =
        suplad(paths, listOf(command), log, extraEnv)

    fun suplad(paths: Paths, args: List<String>, log: (String) -> Unit, extraEnv: Map<String, String> = emptyMap()): Int =
        run(paths, listOf(File(paths.bin, "bash").absolutePath, paths.suplad.absolutePath) + args, log, extraEnv)
}
