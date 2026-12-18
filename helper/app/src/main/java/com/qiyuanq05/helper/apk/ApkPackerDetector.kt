package com.qiyuanq05.helper.apk

import java.io.File
import java.util.zip.ZipFile

data class PackerDetectionResult(
    val isPacked: Boolean,
    val packerName: String? = null,
    val matchedIndicators: List<String> = emptyList()
)

/**
 * Fast ZIP central-directory & Application class scanner that detects common Android APK packers/shells.
 * Some packers add integrity checks or abnormal class layouts, which may affect installation or runtime behavior.
 */
object ApkPackerDetector {

    private data class PackerRule(
        val name: String,
        val pathPatterns: List<Regex> = emptyList(),
        val exactEntries: Set<String> = emptySet(),
        val appClassPrefixes: List<String> = emptyList()
    )

    private val RULES = listOf(
        PackerRule(
            name = "360 加固",
            exactEntries = setOf(
                "assets/.jgapp",
                "assets/libjiagu.so",
                "assets/libjiagu_a64.so",
                "assets/libjiagu_x86.so",
                "assets/libjiagu_x64.so",
                "assets/jiagu_data.bin"
            ),
            pathPatterns = listOf(
                Regex("""^(assets|lib/[^/]+)/libjiagu[^/]*\.so$"""),
                Regex("""^lib/[^/]+/libprotectClass\.so$""")
            ),
            appClassPrefixes = listOf("com.stub.StubApp", "com.qihoo.util.StubApp")
        ),
        PackerRule(
            name = "腾讯乐固 / 御安全",
            exactEntries = setOf(
                "assets/tosversion",
                "assets/0OO00l111l1l",
                "assets/0OO00oo01l1l",
                "assets/mix.dex",
                "assets/mixz.dex"
            ),
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libshell[ax]-[^/]+\.so$"""),
                Regex("""^lib/[^/]+/libtup\.so$"""),
                Regex("""^lib/[^/]+/libtx_shell[^/]*\.so$""")
            ),
            appClassPrefixes = listOf(
                "com.tencent.StubShell.TxAppEntry",
                "com.wrapper.proxyapplication.WrapperProxyApplication"
            )
        ),
        PackerRule(
            name = "爱加密",
            exactEntries = setOf(
                "assets/ijiami.dat",
                "assets/ijiami.ajm",
                "assets/af.bin",
                "assets/signed.bin"
            ),
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libexec\.so$"""),
                Regex("""^lib/[^/]+/libexecmain\.so$"""),
                Regex("""^lib/[^/]+/libijmdetect[^/]*\.so$""")
            ),
            appClassPrefixes = listOf("s.h.e.l.l.S", "com.shell.SuperApplication")
        ),
        PackerRule(
            name = "梆梆加固",
            exactEntries = setOf(
                "assets/secData0.jar",
                "assets/SecShell0.jar",
                "assets/libSecShell.so"
            ),
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libsecexe\.so$"""),
                Regex("""^lib/[^/]+/libsecmain\.so$"""),
                Regex("""^lib/[^/]+/libDexHelper[^/]*\.so$"""),
                Regex("""^(assets|lib/[^/]+)/libSecShell[^/]*\.so$""")
            ),
            appClassPrefixes = listOf(
                "com.secneo.apkwrapper.",
                "com.secshell.shellwrapper.",
                "com.bangcle.everisk.shell."
            )
        ),
        PackerRule(
            name = "阿里聚安全 / 阿里云加固",
            exactEntries = setOf("assets/aliprotect.dat"),
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libmobisec[^/]*\.so$"""),
                Regex("""^lib/[^/]+/libdemolish[^/]*\.so$"""),
                Regex("""^lib/[^/]+/libaliutils\.so$"""),
                Regex("""^lib/[^/]+/libzuma\.so$"""),
                Regex("""^lib/[^/]+/libpreverify1\.so$""")
            ),
            appClassPrefixes = listOf(
                "com.ali.mobisecenhance.",
                "com.taobao.dp.StubApplication"
            )
        ),
        PackerRule(
            name = "百度加固",
            exactEntries = setOf("assets/baiduprotect1.jar", "assets/baiduprotect.jar"),
            pathPatterns = listOf(Regex("""^lib/[^/]+/libbaiduprotect[^/]*\.so$""")),
            appClassPrefixes = listOf("com.baidu.protect.StubApplication")
        ),
        PackerRule(
            name = "网易易盾",
            pathPatterns = listOf(Regex("""^lib/[^/]+/libnesec[^/]*\.so$""")),
            appClassPrefixes = listOf("com.netease.nis.wrapper.")
        ),
        PackerRule(
            name = "顶象加固",
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libx3g\.so$"""),
                Regex("""^lib/[^/]+/libdxbase\.so$""")
            ),
            appClassPrefixes = listOf("com.dx.mobile.risk.")
        ),
        PackerRule(
            name = "娜迦加固",
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/lib(ddog|fdog|edog|chaosvmp)\.so$""")
            ),
            appClassPrefixes = listOf("com.nagain.naga.")
        ),
        PackerRule(
            name = "几维安全",
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libkws(cmm|cr|linker)\.so$""")
            ),
            appClassPrefixes = listOf("com.kiwisec.kiwivm.")
        ),
        PackerRule(
            name = "通付盾加固",
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/libegis\.so$"""),
                Regex("""^lib/[^/]+/libNSaferOnly\.so$""")
            ),
            appClassPrefixes = listOf("com.payegis.ProxyApplication")
        ),
        PackerRule(
            name = "盛大 / 珊瑚 / 通用加壳",
            exactEntries = setOf("assets/mosec.dat"),
            pathPatterns = listOf(
                Regex("""^lib/[^/]+/lib(apkprotect2|nqshield|mogusec|mogusecurity|uusafe|itsec|xloader|vmp)\.so$""")
            )
        )
    )

    fun detect(apkFile: File, applicationClassName: String? = null): PackerDetectionResult {
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val entries = mutableListOf<String>()
                val enumEntries = zip.entries()
                while (enumEntries.hasMoreElements()) {
                    entries.add(enumEntries.nextElement().name)
                }
                detectFromEntries(entries, applicationClassName)
            }
        }.getOrElse {
            PackerDetectionResult(isPacked = false)
        }
    }

    fun detectFromEntries(
        entryNames: Collection<String>,
        applicationClassName: String? = null
    ): PackerDetectionResult {
        val entrySet = entryNames.toHashSet()
        for (rule in RULES) {
            val hits = mutableListOf<String>()

            if (!applicationClassName.isNullOrBlank()) {
                for (prefix in rule.appClassPrefixes) {
                    if (applicationClassName == prefix || applicationClassName.startsWith(prefix)) {
                        hits.add("Application: $applicationClassName")
                        break
                    }
                }
            }

            for (exact in rule.exactEntries) {
                if (exact in entrySet) {
                    hits.add(exact)
                }
            }

            if (rule.pathPatterns.isNotEmpty()) {
                for (name in entryNames) {
                    if (rule.pathPatterns.any { it.matches(name) }) {
                        if (name !in hits) hits.add(name)
                    }
                }
            }

            if (hits.isNotEmpty()) {
                return PackerDetectionResult(
                    isPacked = true,
                    packerName = rule.name,
                    matchedIndicators = hits.take(4)
                )
            }
        }
        return PackerDetectionResult(isPacked = false)
    }
}
