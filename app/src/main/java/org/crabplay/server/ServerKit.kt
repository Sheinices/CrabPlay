package org.crabplay.server

import android.content.Context
import dalvik.system.PathClassLoader
import org.crabplay.updates.InstalledModule
import org.crabplay.updates.ModuleKind
import org.crabplay.updates.installedModule
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException

/** JNI methods belong to the class loader for one signed, installed version of the server. */
internal class ServerKit private constructor(val module: InstalledModule, type: Class<*>) {
    private val nativeStart = type.getMethod(
        "nativeStartConfigured",
        Context::class.java,
        Integer.TYPE,
        String::class.java,
        Integer.TYPE,
        String::class.java,
        String::class.java,
        String::class.java,
        Integer.TYPE,
    )
    private val nativeStop = type.getMethod("nativeStop")
    private val nativePort = type.getMethod("nativePort")
    private val nativeSetLanAddress = try {
        type.getMethod("nativeSetLanAddress", String::class.java)
    } catch (_: NoSuchMethodException) {
        null
    }
    val supportsLan: Boolean get() = nativeSetLanAddress != null

    fun start(
        context: Context,
        port: Int,
        directory: File,
        webDav: Boolean,
        username: String,
        password: String,
        probe: String,
        prisma: Boolean,
    ): Int {
        val result = nativeStart.invoke(
            null,
            context.applicationContext,
            port,
            directory.absolutePath,
            if (webDav) 1 else 0,
            username,
            password,
            probe,
            if (prisma) 1 else 0,
        ) as Int
        return checkedServerPort(result, port)
    }

    fun stop() {
        val result = nativeStop.invoke(null) as Int
        if (result != 0) throw IOException("CrabServer failed to stop ($result)")
    }

    fun port(): Int {
        val result = nativePort.invoke(null) as Int
        check(result in 0..65535) { "CrabServer returned invalid status ($result)" }
        return result
    }

    fun setLanAddress(address: String?, port: Int): LanState {
        val update = nativeSetLanAddress ?: return LanState.UpdateRequired
        val result = try {
            update.invoke(null, address.orEmpty()) as Int
        } catch (error: InvocationTargetException) {
            // A module built locally with an older AAR can have the Java method only.
            if (error.cause is UnsatisfiedLinkError) return LanState.UpdateRequired
            throw error
        } catch (_: UnsatisfiedLinkError) {
            return LanState.UpdateRequired
        }
        return when {
            result != 0 -> LanState.Failed
            address == null -> LanState.Waiting
            else -> LanState.Listening("http://$address:$port")
        }
    }

    companion object {
        fun load(context: Context, module: InstalledModule): ServerKit {
            val loader = PathClassLoader(
                module.sourceDir,
                module.nativeLibraryDir,
                context.applicationContext.classLoader,
            )
            // Delay the static System.loadLibrary call until the package has been checked again.
            val type = Class.forName("org.crabserver.CrabServerKit", false, loader)
            check(type.classLoader === loader) { "Unexpected parent copy of CrabServerKit" }
            val kit = ServerKit(module, type)
            check(context.installedModule(ModuleKind.SERVER) == module) { "Server package changed while loading" }
            // A failed native initializer poisons its class. Only cache a successfully loaded kit.
            kit.port()
            return kit
        }
    }
}

internal fun checkedServerPort(result: Int, requested: Int): Int {
    // Only START_FAILED can be a bind conflict. Configuration or lifecycle errors must not retry.
    if (result == -3) throw IOException("CrabServer could not bind or start")
    check(result in 1..65535 && (requested == 0 || result == requested)) {
        "Unexpected CrabServer start result ($result)"
    }
    return result
}
