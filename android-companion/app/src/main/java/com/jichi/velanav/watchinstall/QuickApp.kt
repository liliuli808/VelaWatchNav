package com.jichi.velanav.watchinstall

/** 手表应用列表中的一项；fingerprint 由手表返回，用于卸载/启动时定位应用。 */
class QuickApp(
    val packageName: String,
    val name: String,
    fingerprint: ByteArray,
    val reported3: Long,
    val reported4: Long
) {
    val fingerprint: ByteArray = fingerprint.copyOf()

    companion object {
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

        fun validPackage(value: String?): Boolean =
            value != null && value.length <= 200 && PACKAGE.matches(value)
    }
}
