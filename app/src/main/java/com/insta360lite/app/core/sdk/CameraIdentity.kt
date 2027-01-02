package com.insta360lite.app.core.sdk

import com.arashivision.sdk.camera.core.model.CameraType
import java.util.Locale

/** Model names are display hints only. Capture and preview capabilities come from the connected device. */
object CameraIdentity {
    val families = mapOf(
        "X series" to mapOf(
            CameraType.X6 to "X6",
            CameraType.X5 to "X5",
            CameraType.X4_AIR to "X4 Air",
            CameraType.X4 to "X4",
            CameraType.X3 to "X3",
        ),
        "ONE series" to mapOf(
            CameraType.ONE_RS to "ONE RS",
            CameraType.ONE_R to "ONE R",
            CameraType.ONE_X2 to "ONE X2",
            CameraType.ONE_X to "ONE X",
        ),
        "GO series" to mapOf(
            CameraType.GO_ULTRA to "GO Ultra",
            CameraType.GO_3S to "GO 3S",
            CameraType.GO_3 to "GO 3",
            CameraType.GO_2 to "GO 2",
            CameraType.GO to "GO",
        ),
        "Ace series" to mapOf(
            CameraType.ACE_PRO_2 to "Ace Pro 2",
            CameraType.ACE_PRO to "Ace Pro",
            CameraType.ACE to "Ace",
        ),
        "Other models" to mapOf(
            CameraType.SPHERE to "Sphere",
            CameraType.NANO_S to "Nano S",
        ),
    )
    val labels = buildMap { families.values.forEach { putAll(it) } }

    private val aliases = labels.mapNotNull { (type, label) ->
        type.getProductCode().takeIf(String::isNotBlank)?.uppercase(Locale.ROOT)?.let { it to label }
    }.toMap() + mapOf(
        "IAC4" to "Ace Pro 3", "IAC3" to "Ace Pro 2",
        "IAC2" to "Ace Pro", "IAC1" to "Ace", "TC4" to "GO Ultra",
        "TC2" to "GO 3S", "B2" to "X4 Air",
        "C9" to "X6", "A3" to "X5", "DLC4" to "X4",
        "ONE2" to "ONE X",
    )
    private val separators = Regex("[\\s_-]+")
    private val brand = Regex("^Insta360\\s*", RegexOption.IGNORE_CASE)
    private val nonCamera = Regex("^(FLOW|LUNA|MIC|TRC|RX|LINK)(?:\\b|\\d)", RegexOption.IGNORE_CASE)
    private val extension = Regex("\\.(OSC|ONE)$", RegexOption.IGNORE_CASE)
    private val patterns = (labels.values + "Ace Pro 3").sortedByDescending { it.length }.map { label ->
        val match = label.split(" ").joinToString("\\s*") { Regex.escape(it) }
        label to Regex("^$match(?=\\s|$)", RegexOption.IGNORE_CASE)
    }

    private fun stem(raw: String) = raw.trim().trim('"').substringBefore('(').trim()
        .replace(extension, "").replace(separators, " ").replace(brand, "").trim()

    private fun known(text: String): String? {
        aliases[text.substringBefore(' ').uppercase(Locale.ROOT)]?.let { return it }
        return patterns.firstOrNull { it.second.containsMatchIn(text) }?.first
    }

    fun modelHint(raw: String): String {
        val base = stem(raw)
        known(base)?.let { return it }
        val suffix = base.substringAfterLast(' ')
        return if (' ' in base && suffix.length in 4..10 && suffix.any(Char::isDigit)) {
            base.substringBeforeLast(' ')
        } else base
    }

    fun displayName(type: CameraType, raw: String): String {
        val name = labels[type] ?: modelHint(raw).takeUnless { it.isBlank() || it.equals("unknown", true) }
        return if (name == null) "Insta360 Camera" else "Insta360 $name"
    }

    fun isCameraHotspot(raw: String): Boolean {
        val ssid = raw.trim().trim('"')
        val name = stem(ssid)
        if (name.isBlank() || name.equals("<unknown ssid>", true) || nonCamera.containsMatchIn(name)) return false
        val branded = ssid.startsWith("Insta360", true)
        val cameraSuffix = extension.containsMatchIn(ssid)
        // Other manufacturers also use .OSC. A bare short code or generic name is ambiguous.
        if (known(name) == null) return branded && cameraSuffix
        return branded || cameraSuffix || (patterns.any { it.second.containsMatchIn(name) } &&
            name.substringAfterLast(' ').let { it.length >= 4 && it.any(Char::isDigit) })
    }

    /** A matching model alone is ambiguous when two identical cameras are nearby. */
    fun matchesDevice(ssid: String, bleName: String): Boolean {
        val a = stem(ssid)
        val b = stem(bleName)
        if (a.isBlank() || b.isBlank()) return false
        val model = known(a) ?: return false
        if (model != known(b)) return false
        fun id(text: String): String? {
            if (!text.contains(' ')) return null
            if (text.replace(" ", "").equals(model.replace(" ", ""), true)) return null
            val unique = text.substringAfterLast(' ')
            return unique.takeIf { it.length >= 4 && it.all(Char::isLetterOrDigit) }
        }
        val expected = id(a) ?: return false
        return expected.equals(id(b), true)
    }
}
