/**
 * The version an APK carries: [name] is what the user reads, [code] is what Android compares to
 * decide whether an APK is an update.
 */
data class AppVersion(val name: String, val code: Int) {
    companion object {
        /** Version of builds made outside a release tag. */
        val DEVELOPMENT = AppVersion(name = "0.0.0-dev", code = 1)

        private val TAG = Regex("""v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""")

        /** Largest versionCode Google Play and Android tooling accept. */
        private const val MAX_VERSION_CODE = 2_100_000_000L

        /**
         * Reads a release tag `vX.Y.Z`: the name is `X.Y.Z` and the code is `X*10000 + Y*100 + Z`,
         * so Y and Z must stay below 100. Throws [IllegalArgumentException] for any other tag, so a
         * malformed tag fails the release instead of publishing a misnumbered APK.
         */
        fun fromTag(tag: String): AppVersion {
            val (x, y, z) = requireNotNull(TAG.matchEntire(tag)) {
                "Release tag \"$tag\" must look like vX.Y.Z, without leading zeros"
            }.destructured.toList().map { it.toLongOrNull() ?: Long.MAX_VALUE }
            require(y < 100 && z < 100) {
                "Release tag \"$tag\": Y and Z must stay between 0 and 99"
            }
            val code = x.coerceAtMost(MAX_VERSION_CODE) * 10_000 + y * 100 + z
            require(code in 1..MAX_VERSION_CODE) {
                "Release tag \"$tag\" gives versionCode $code, outside 1..$MAX_VERSION_CODE"
            }
            return AppVersion(name = "$x.$y.$z", code = code.toInt())
        }
    }
}
