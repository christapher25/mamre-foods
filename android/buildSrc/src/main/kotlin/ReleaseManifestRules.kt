package com.mamre.build

import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Doc 2 s6 (review item 8): the release app opens ONE door, the launcher. The MERGED release manifest must hold no activity but
 * the launcher and no exported provider, service or receiver except the known library entries in [allowed]. A component with an
 * intent filter and no exported attribute counts as exported. Pure: it reads manifest TEXT, so it is tested on samples; the Gradle
 * task verifyReleaseComponents feeds it the merged manifest and fails the build on any problem.
 */
object ReleaseManifestRules {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    /**
     * Doc 1 A-26 (owner decision 2 December 2026): the automatic Google backup is on, and never without the two rule files. Without
     * them Android would copy everything, encrypted or not. What the files say is pinned by SingleGateManifestTest.
     */
    fun backupProblems(manifestXml: String): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val app = factory.newDocumentBuilder().parse(manifestXml.byteInputStream()).getElementsByTagName("application").item(0) as Element
        val expected = mapOf(
            "allowBackup" to "true",
            "dataExtractionRules" to "@xml/data_extraction_rules",
            "fullBackupContent" to "@xml/backup_rules",
        )
        return expected.filter { (name, value) -> app.getAttributeNS(ANDROID_NS, name) != value }
            .map { (name, value) -> "android:$name must be \"$value\", not \"${app.getAttributeNS(ANDROID_NS, name)}\"" }
    }

    /** Permissions the release app must never hold (Doc 2 s6, N18; A1 item 5). Printing needs none of these. */
    val forbiddenPermissions: Set<String> = setOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_WIFI_STATE",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO",
        "android.permission.QUERY_ALL_PACKAGES",
    )

    /** Allowed for printing: BLUETOOTH_CONNECT, and legacy BLUETOOTH only up to SDK 30. */
    fun permissionProblems(manifestXml: String): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val document = factory.newDocumentBuilder().parse(manifestXml.byteInputStream())
        val nodes = document.getElementsByTagName("uses-permission")
        val problems = mutableListOf<String>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            val name = e.getAttributeNS(ANDROID_NS, "name")
            if (name in forbiddenPermissions) problems += "the release manifest requests forbidden permission $name"
            if (name == "android.permission.BLUETOOTH" && e.getAttributeNS(ANDROID_NS, "maxSdkVersion") != "30") {
                problems += "android.permission.BLUETOOTH must carry maxSdkVersion 30"
            }
        }
        return problems
    }

    /** One line per door that should not be open; empty when the manifest is as it should be. */
    fun problems(manifestXml: String, allowed: Set<String>): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val document = factory.newDocumentBuilder().parse(manifestXml.byteInputStream())
        val app = document.getElementsByTagName("application").item(0) as Element

        fun children(tag: String, of: Element = app): List<Element> =
            (0 until of.getElementsByTagName(tag).length).map { of.getElementsByTagName(tag).item(it) as Element }
        fun Element.nameAttr() = getAttributeNS(ANDROID_NS, "name")
        fun Element.isLauncher() = children("intent-filter", this).any { f ->
            fun has(tag: String, v: String) = children(tag, f).any { it.nameAttr() == v }
            has("action", "android.intent.action.MAIN") && has("category", "android.intent.category.LAUNCHER")
        }
        fun Element.isExported() = when (getAttributeNS(ANDROID_NS, "exported")) {
            "true" -> true
            "false" -> false
            else -> getElementsByTagName("intent-filter").length > 0
        }

        val problems = mutableListOf<String>()
        for (tag in listOf("activity", "activity-alias")) {
            children(tag).filterNot { it.isLauncher() }.forEach { problems += "$tag ${it.nameAttr()} is not the launcher" }
        }
        val launchers = children("activity").count { it.isLauncher() } + children("activity-alias").count { it.isLauncher() }
        if (launchers != 1) problems += "expected exactly one launcher activity, found $launchers"
        for (tag in listOf("provider", "service", "receiver")) {
            children(tag).filter { it.isExported() && it.nameAttr() !in allowed }
                .forEach { problems += "exported $tag ${it.nameAttr()} is not on the allowlist" }
        }
        return problems
    }
}
