package dev.quickcode.mobile

import dev.quickcode.mobile.data.runtime.RuntimeManifestParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeManifestTest {

    @Test
    fun packagedManifestPinsUbuntu2404Arm64AndAllFiveAgents() {
        val candidates = listOf(
            File("src/main/assets/runtime/manifest.json"),
            File("app/src/main/assets/runtime/manifest.json"),
        )
        val manifestFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate runtime/manifest.json")

        val spec = RuntimeManifestParser.parse(manifestFile.readText())
        assertEquals(1, spec.schema)
        assertEquals("arm64-v8a", spec.arch)
        assertEquals("ubuntu-24.04.5-base-arm64", spec.rootfs.id)
        assertEquals("a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2", spec.rootfs.sha256)
        assertEquals(3413L, spec.rootfs.entries)

        val ids = spec.components.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf("ubuntu-rootfs", "quickcode-agentd", "antigravity", "opencode", "claude", "codex", "dsh")))
    }
}
