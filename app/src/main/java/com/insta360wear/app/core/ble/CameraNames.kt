package com.insta360wear.app.core.ble

/** Used in addition to the advertised BE80 service, which may be absent in a scan response. */
object CameraNames {
    private val pattern = Regex(
        """^(?:INSTA360|X[3-9](?:\s*AIR)?|ONE(?:\s*(?:X2?|RS?|2))?|ACE(?:\s*PRO\s*\d?)?|GO(?:\s*(?:ULTRA|[2-9]S?))?|SPHERE|NANO(?:\s*S)?|EVO)(?:$|[ ._()\-]|\d)""",
        RegexOption.IGNORE_CASE,
    )

    fun matches(name: String) = pattern.containsMatchIn(name.trim())
}
