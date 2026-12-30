package dev.quickcode.mobile.data.runtime

import android.content.Context
import org.json.JSONObject

internal data class RootfsSpec(
    val id: String,
    val base: String,
    val arch: String,
    val url: String,
    val sha256: String,
    val entries: Long,
    val minimumFreeBytes: Long,
)

internal data class ComponentSpec(
    val id: String,
    val displayName: String,
    val version: String,
    val url: String,
    val sha256: String,
    val required: Boolean,
    val markerFile: String,
)

internal data class RuntimeManifestSpec(
    val schema: Int,
    val arch: String,
    val prootVersion: String,
    val rootfs: RootfsSpec,
    val components: List<ComponentSpec>,
)

internal object RuntimeManifestParser {
    fun parse(jsonText: String): RuntimeManifestSpec {
        val root = JSONObject(jsonText)
        val schema = root.getInt("schema")
        require(schema == 1) { "Unsupported runtime manifest schema $schema" }
        val arch = root.getString("arch")
        require(arch == "arm64-v8a") { "Unsupported runtime architecture $arch" }

        val r = root.getJSONObject("rootfs")
        val rootfs = RootfsSpec(
            id = r.getString("id"),
            base = r.getString("base"),
            arch = r.getString("arch"),
            url = r.getString("url"),
            sha256 = r.getString("sha256"),
            entries = r.getLong("entries"),
            minimumFreeBytes = r.getLong("minimumFreeBytes"),
        )
        require(rootfs.url.startsWith("https://") && rootfs.sha256.length == 64) {
            "Rootfs descriptor must have pinned HTTPS URL and 64-char SHA-256"
        }

        val arr = root.getJSONArray("components")
        val components = buildList {
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                add(
                    ComponentSpec(
                        id = c.getString("id"),
                        displayName = c.getString("display_name"),
                        version = c.optString("version", "latest"),
                        url = c.optString("url", ""),
                        sha256 = c.optString("sha256", ""),
                        required = c.optBoolean("required", false),
                        markerFile = c.optString("marker_file", ""),
                    ),
                )
            }
        }
        return RuntimeManifestSpec(
            schema = schema,
            arch = arch,
            prootVersion = root.optString("prootVersion", "5.1.107.92"),
            rootfs = rootfs,
            components = components,
        )
    }

    fun readAsset(context: Context): RuntimeManifestSpec =
        context.assets.open("runtime/manifest.json").bufferedReader().use { parse(it.readText()) }
}
