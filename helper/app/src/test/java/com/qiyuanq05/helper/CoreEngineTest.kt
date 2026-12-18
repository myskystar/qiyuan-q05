package com.qiyuanq05.helper

import com.qiyuanq05.helper.adb.AdbClient
import com.qiyuanq05.helper.adb.AdbCommandRunner
import com.qiyuanq05.helper.adb.AdbCrypto
import com.qiyuanq05.helper.adb.AdbPacket
import com.qiyuanq05.helper.adb.AdbProtocol
import com.qiyuanq05.helper.adb.CarAppManager
import com.qiyuanq05.helper.adb.CarPermissionGrantManager
import com.qiyuanq05.helper.adb.CubeLanClient
import com.qiyuanq05.helper.adb.NormalizedAdbAction
import com.qiyuanq05.helper.adb.PolicyControlState
import com.qiyuanq05.helper.adb.TcpAdbTransport
import com.qiyuanq05.helper.logging.LogSanitizer
import com.qiyuanq05.helper.model.AppTab
import com.qiyuanq05.helper.model.AudioCategoryCatalog
import com.qiyuanq05.helper.model.ConnectionMode
import com.qiyuanq05.helper.model.CubeConfirmAction
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.model.PushContentMode
import com.qiyuanq05.helper.model.defaultPipelineSteps
import com.qiyuanq05.helper.apk.ApkPackerDetector
import com.qiyuanq05.helper.viewmodel.InstallerViewModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class CoreEngineTest {

    @Test
    fun packerDetectorRecognizesReal360JiaguAndCleanApks() {
        val capturedSdApk = File(
            "C:\\Users\\Work\\.gemini\\antigravity\\scratch\\mock-adb-server\\captured_files\\20261210_082120_583162_C0014_data_local_tmp_sd.apk"
        )
        if (capturedSdApk.exists()) {
            val res = ApkPackerDetector.detect(capturedSdApk, "com.stub.StubApp")
            assertTrue("Expected sd.apk to be detected as packed", res.isPacked)
            assertEquals("360 加固", res.packerName)
            assertTrue(res.matchedIndicators.any { it.contains("libjiagu") || it.contains("StubApp") })
        }

        // Verify Tencent Legu / IJiami / Clean patterns
        val legu = ApkPackerDetector.detectFromEntries(
            listOf("AndroidManifest.xml", "classes.dex", "lib/arm64-v8a/libshella-4.1.0.29.so")
        )
        assertTrue(legu.isPacked)
        assertEquals("腾讯乐固 / 御安全", legu.packerName)

        val clean = ApkPackerDetector.detectFromEntries(
            listOf("AndroidManifest.xml", "classes.dex", "resources.arsc", "lib/arm64-v8a/libapp.so"),
            "com.example.MyApp"
        )
        assertFalse("Clean APK must not trigger packer warning", clean.isPacked)
    }


    @Test
    fun adbClientAuthPushInstallAndCleanupEndToEnd() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val crypto = AdbCrypto(kp)
        val token = ByteArray(20) { (it + 11).toByte() }
        val payloadBytes = ByteArray(150_000) { (it * 31 and 0xFF).toByte() }

        val receivedShellCmds = CopyOnWriteArrayList<String>()
        val receivedPushedFile = ByteArrayOutputStream()
        var receivedRemotePath = ""

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            server.accept().use { sock ->
                val dis = DataInputStream(sock.getInputStream())
                val os = sock.getOutputStream()

                fun readPkt(): AdbPacket {
                    val hdr = ByteArray(24)
                    dis.readFully(hdr)
                    val p = AdbPacket.parseHeader(hdr)
                    val data = if (p.dataLength > 0) ByteArray(p.dataLength).also { dis.readFully(it) } else ByteArray(0)
                    return AdbPacket(p.command, p.arg0, p.arg1, data)
                }

                fun sendPkt(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
                    val pkt = AdbPacket(cmd, a0, a1, data)
                    os.write(pkt.headerBytes())
                    if (data.isNotEmpty()) os.write(data)
                    os.flush()
                }

                // 1. Expect CNXN -> challenge with AUTH_TOKEN
                val cnxn = readPkt()
                assertEquals(AdbProtocol.A_CNXN, cnxn.command)
                sendPkt(AdbProtocol.A_AUTH, AdbProtocol.AUTH_TOKEN, 0, token)

                // 2. Expect AUTH_SIGNATURE -> verify RSA signature against kp.public
                val authSig = readPkt()
                assertEquals(AdbProtocol.A_AUTH, authSig.command)
                assertEquals(AdbProtocol.AUTH_SIGNATURE, authSig.arg0)
                val verifier = Signature.getInstance("NONEwithRSA")
                verifier.initVerify(kp.public)
                verifier.update(
                    byteArrayOf(
                        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
                        0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
                    )
                )
                verifier.update(token)
                assertTrue("ADB RSA token signature must verify", verifier.verify(authSig.data))

                // Reply CNXN with small 16KB maxdata to exercise chunking & OKAY flow control
                sendPkt(AdbProtocol.A_CNXN, 0x01000001, 16384, "device::ro.product.model=OEMCar\u0000".toByteArray())

                // 3. Handle OPEN streams (getprops, sync:, shell:pm install, shell:rm -rf)
                val syncBuf = ByteArrayOutputStream()
                var syncLocalId = 0
                var syncRemoteId = 0
                var nextServerId = 100

                try {
                    while (true) {
                        val pkt = readPkt()
                        when (pkt.command) {
                            AdbProtocol.A_OPEN -> {
                                val clientId = pkt.arg0
                                val srvId = nextServerId++
                                val svc = pkt.data.toString(Charsets.UTF_8).trimEnd('\u0000')
                                sendPkt(AdbProtocol.A_OKAY, srvId, clientId)
                                if (svc == "sync:") {
                                    syncLocalId = srvId
                                    syncRemoteId = clientId
                                } else if (svc.startsWith("shell:")) {
                                    val cmd = svc.removePrefix("shell:")
                                    receivedShellCmds.add(cmd)
                                    val reply = when {
                                        cmd.contains("ro.product.model") -> "M=OEM UNI-V\nR=11\n"
                                        cmd.startsWith("pm install") -> "Success\n"
                                        else -> ""
                                    }
                                    if (reply.isNotEmpty()) {
                                        sendPkt(AdbProtocol.A_WRTE, srvId, clientId, reply.toByteArray())
                                        readPkt() // consume client OKAY
                                    }
                                    sendPkt(AdbProtocol.A_CLSE, srvId, clientId)
                                }
                            }

                            AdbProtocol.A_WRTE -> {
                                val clientId = pkt.arg0
                                val srvId = pkt.arg1
                                sendPkt(AdbProtocol.A_OKAY, srvId, clientId)
                                if (srvId == syncLocalId) {
                                    syncBuf.write(pkt.data)
                                    // Parse complete sync messages incrementally
                                    val arr = syncBuf.toByteArray()
                                    if (arr.size >= 8) {
                                        var pos = 0
                                        var doneFound = false
                                        val tmpData = ByteArrayOutputStream()
                                        var parsedPath = ""
                                        while (pos + 8 <= arr.size) {
                                            val tag = String(arr, pos, 4, Charsets.US_ASCII)
                                            val arg = ByteBuffer.wrap(arr, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                                            pos += 8
                                            when (tag) {
                                                "SEND" -> {
                                                    if (pos + arg > arr.size) break
                                                    parsedPath = String(arr, pos, arg, Charsets.UTF_8)
                                                    pos += arg
                                                }
                                                "DATA" -> {
                                                    if (pos + arg > arr.size) break
                                                    tmpData.write(arr, pos, arg)
                                                    pos += arg
                                                }
                                                "DONE" -> {
                                                    doneFound = true
                                                    receivedRemotePath = parsedPath
                                                    receivedPushedFile.reset()
                                                    receivedPushedFile.write(tmpData.toByteArray())
                                                }
                                                "QUIT" -> {
                                                    sendPkt(AdbProtocol.A_CLSE, syncLocalId, syncRemoteId)
                                                }
                                            }
                                        }
                                        if (doneFound && !arr.copyOfRange(arr.size - 8, arr.size).toString(Charsets.US_ASCII).startsWith("QUIT")) {
                                            sendPkt(AdbProtocol.A_WRTE, syncLocalId, syncRemoteId, "OKAY\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII))
                                        }
                                    }
                                }
                            }

                            AdbProtocol.A_OKAY, AdbProtocol.A_CLSE -> Unit
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        val tmpApk = File.createTempFile("push_test_", ".apk")
        tmpApk.writeBytes(payloadBytes)
        try {
            TcpAdbTransport("127.0.0.1", server.localPort).use { transport ->
                AdbClient(transport, crypto).use { client ->
                    val info = client.connect()
                    assertEquals("OEM UNI-V", info.model)
                    assertEquals("11", info.androidRelease)

                    var lastSent = 0L
                    client.pushFile(tmpApk, "/data/local/tmp/qiyuan_helper_install.apk") { sent, total, _ ->
                        lastSent = sent
                        assertEquals(payloadBytes.size.toLong(), total)
                    }
                    assertEquals(payloadBytes.size.toLong(), lastSent)

                    val installOut = client.execShell("pm install -r /data/local/tmp/qiyuan_helper_install.apk")
                    assertTrue(installOut.contains("Success"))
                    client.execShell("rm -rf /data/local/tmp/qiyuan_helper_install.apk")
                }
            }

            assertTrue(receivedRemotePath.startsWith("/data/local/tmp/qiyuan_helper_install.apk,"))
            assertArrayEquals("Pushed APK bytes must match verbatim", payloadBytes, receivedPushedFile.toByteArray())
            assertTrue(receivedShellCmds.any { it == "pm install -r /data/local/tmp/qiyuan_helper_install.apk" })
            assertTrue(receivedShellCmds.any { it == "rm -rf /data/local/tmp/qiyuan_helper_install.apk" })
        } finally {
            tmpApk.delete()
            server.close()
        }
    }

    @Test
    fun adbClientShellV2UsesUserProvidedPassword() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val crypto = AdbCrypto(kp)
        val receivedPasswords = CopyOnWriteArrayList<String>()

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            server.accept().use { sock ->
                val dis = DataInputStream(sock.getInputStream())
                val os = sock.getOutputStream()

                fun readPkt(): AdbPacket {
                    val hdr = ByteArray(24)
                    dis.readFully(hdr)
                    val p = AdbPacket.parseHeader(hdr)
                    val data = if (p.dataLength > 0) ByteArray(p.dataLength).also { dis.readFully(it) } else ByteArray(0)
                    return AdbPacket(p.command, p.arg0, p.arg1, data)
                }

                fun sendPkt(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
                    val pkt = AdbPacket(cmd, a0, a1, data)
                    os.write(pkt.headerBytes())
                    if (data.isNotEmpty()) os.write(data)
                    os.flush()
                }

                fun v2Frame(id: Int, data: ByteArray): ByteArray =
                    ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN)
                        .put(id.toByte()).putInt(data.size).put(data).array()

                val cnxn = readPkt()
                assertEquals(AdbProtocol.A_CNXN, cnxn.command)
                sendPkt(
                    AdbProtocol.A_CNXN,
                    0x01000001,
                    262144,
                    "device::ro.product.name=q05_car;ro.product.model=q05_headunit;features=cmd,stat_v2,shell_v2\u0000".toByteArray()
                )

                var nextId = 200
                val streamCmds = mutableMapOf<Int, String>()
                try {
                    while (true) {
                        val pkt = readPkt()
                        when (pkt.command) {
                            AdbProtocol.A_OPEN -> {
                                val cid = pkt.arg0
                                val sid = nextId++
                                val svc = pkt.data.toString(Charsets.UTF_8).trimEnd('\u0000')
                                streamCmds[sid] = svc
                                sendPkt(AdbProtocol.A_OKAY, sid, cid)
                                // Simulate OEM password gate on every shell_v2 command
                                sendPkt(AdbProtocol.A_WRTE, sid, cid, v2Frame(1, "please input verify password:".toByteArray()))
                            }
                            AdbProtocol.A_WRTE -> {
                                val cid = pkt.arg0
                                val sid = pkt.arg1
                                sendPkt(AdbProtocol.A_OKAY, sid, cid)
                                if (pkt.data.size >= 5 && pkt.data[0].toInt() == 0) {
                                    val len = ByteBuffer.wrap(pkt.data, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                                    val text = String(pkt.data, 5, len, Charsets.UTF_8)
                                    receivedPasswords.add(text)
                                    if (text == "test-shell-pass\n") {
                                        val svc = streamCmds[sid].orEmpty()
                                        val out = if (svc.contains("pm install")) {
                                            "Success\n"
                                        } else {
                                            "M=q05_headunit\nR=9\nA=arm64-v8a\n"
                                        }
                                        sendPkt(AdbProtocol.A_WRTE, sid, cid, v2Frame(1, out.toByteArray()))
                                        sendPkt(AdbProtocol.A_WRTE, sid, cid, v2Frame(3, byteArrayOf(0)))
                                        sendPkt(AdbProtocol.A_CLSE, sid, cid)
                                    }
                                }
                            }
                            AdbProtocol.A_OKAY, AdbProtocol.A_CLSE -> Unit
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        try {
            TcpAdbTransport("127.0.0.1", server.localPort).use { transport ->
                AdbClient(transport, crypto, shellPasswordProvider = { "test-shell-pass" }).use { client ->
                    val info = client.connect()
                    assertEquals("q05_headunit", info.model)
                    assertEquals("9", info.androidRelease)
                    assertEquals("arm64-v8a", info.abi)
                    assertTrue(info.supportsShellV2)

                    val res = client.execShell("pm install -r /data/local/tmp/qiyuan_helper_install.apk")
                    assertTrue("Expected Success after user-provided password", res.contains("Success"))
                }
            }
            assertTrue("Must send the user-provided password", receivedPasswords.size >= 2 && receivedPasswords.all { it == "test-shell-pass\n" })
        } finally {
            server.close()
        }
    }

    @Test
    fun policyControlIncrementalFullscreenPreservesExistingApps() {
        // Start from null -> enable A -> enable B -> enable C -> disable B -> disable A & C
        var state = PolicyControlState.parse("null")
        assertFalse(state.hasAnyFullscreen)

        val afterA = state.withPackageFullscreen("mark.via", true)
        assertEquals("immersive.full=mark.via", afterA)
        state = PolicyControlState.parse(afterA)
        assertTrue(state.isPackageFullscreen("mark.via"))

        val afterB = state.withPackageFullscreen("com.autonavi.amapauto", true)
        assertEquals("immersive.full=com.autonavi.amapauto,mark.via", afterB)
        state = PolicyControlState.parse(afterB)
        assertTrue("App A must remain fullscreen after enabling App B", state.isPackageFullscreen("mark.via"))
        assertTrue("App B must be fullscreen", state.isPackageFullscreen("com.autonavi.amapauto"))

        // Preserve unrelated directives while adding App C
        val mixed = PolicyControlState.parse("immersive.status=com.foo:immersive.full=com.autonavi.amapauto,mark.via")
        val afterC = mixed.withPackageFullscreen("tv.danmaku.bili", true)
        assertEquals("immersive.status=com.foo:immersive.full=com.autonavi.amapauto,mark.via,tv.danmaku.bili", afterC)

        // Removing B keeps A and C intact
        val afterRemoveB = PolicyControlState.parse(afterC).withPackageFullscreen("com.autonavi.amapauto", false)
        assertEquals("immersive.status=com.foo:immersive.full=mark.via,tv.danmaku.bili", afterRemoveB)
        val parsedAfterRemoveB = PolicyControlState.parse(afterRemoveB)
        assertTrue(parsedAfterRemoveB.isPackageFullscreen("mark.via"))
        assertTrue(parsedAfterRemoveB.isPackageFullscreen("tv.danmaku.bili"))
        assertFalse(parsedAfterRemoveB.isPackageFullscreen("com.autonavi.amapauto"))

        // Removing all returns null when no other directives exist
        val resetLast = PolicyControlState.parse("immersive.full=mark.via").withPackageFullscreen("mark.via", false)
        assertEquals(null, resetLast)
    }

    @Test
    fun carAppSnapshotParsingIdentifiesThirdPartySystemDisabledAndFullscreen() {
        val sample = """
            ===THIRD===
            package:mark.via
            package:com.autonavi.amapauto
            ===SYSTEM===
            package:com.android.systemui
            package:com.changan.karaoke
            ===DISABLED===
            package:com.changan.karaoke
            ===POLICY===
            immersive.full=mark.via,com.autonavi.amapauto
        """.trimIndent()

        val snap = CarAppManager.parseSnapshotOutput(sample)
        assertEquals(4, snap.apps.size)
        val via = snap.apps.first { it.packageName == "mark.via" }
        assertEquals("Via 浏览器", via.displayName)
        assertFalse(via.isSystem)
        assertFalse(via.isDisabled)
        assertTrue(via.isFullscreen)

        val karaoke = snap.apps.first { it.packageName == "com.changan.karaoke" }
        assertTrue(karaoke.isSystem)
        assertTrue(karaoke.isDisabled)
        assertFalse(karaoke.isFullscreen)

        val sysui = snap.apps.first { it.packageName == "com.android.systemui" }
        assertTrue(sysui.isCriticalSystem)
    }

    @Test
    fun adbCommandRunnerStripsPrefixesAndParsesBatchCommands() {
        val input = """
            # Grant permissions to Via
            adb shell pm grant mark.via android.permission.WRITE_EXTERNAL_STORAGE
            adb -s 192.168.43.100:5555 shell appops set mark.via SYSTEM_ALERT_WINDOW allow
            ./adb.exe shell wm size
            pm grant mark.via android.permission.ACCESS_FINE_LOCATION
            adb reboot
        """.trimIndent()

        val actions = AdbCommandRunner.parseCommands(input)
        assertEquals(5, actions.size)
        assertEquals("pm grant mark.via android.permission.WRITE_EXTERNAL_STORAGE", actions[0].payload)
        assertEquals("appops set mark.via SYSTEM_ALERT_WINDOW allow", actions[1].payload)
        assertEquals("wm size", actions[2].payload)
        assertEquals("pm grant mark.via android.permission.ACCESS_FINE_LOCATION", actions[3].payload)
        assertEquals(NormalizedAdbAction.Mode.DIRECT_SERVICE, actions[4].mode)
        assertEquals("reboot:", actions[4].payload)
    }

    @Test
    fun permissionGrantManagerMergesAccessibilityAndValidatesPackages() {
        // Validate package names and reject unsafe shell inputs
        assertTrue(CarPermissionGrantManager.isValidPackageName("com.qiyuanq05.cube"))
        assertTrue(CarPermissionGrantManager.isValidPackageName("com.q05.catool"))
        assertTrue(CarPermissionGrantManager.isValidPackageName("com.example.carapp"))
        assertFalse(CarPermissionGrantManager.isValidPackageName("catool"))
        assertFalse(CarPermissionGrantManager.isValidPackageName("com.qiyuanq05.cube; rm -rf /"))

        // Incremental merge preserves existing accessibility services and deduplicates shorthand/full names
        val fromNull = CarPermissionGrantManager.mergeColonSeparatedSetting(
            "null",
            CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
        )
        assertEquals(CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY, fromNull)

        val preserved = CarPermissionGrantManager.mergeColonSeparatedSetting(
            "com.example.other/com.example.other.AccService",
            CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
        )
        assertEquals(
            "com.example.other/com.example.other.AccService:${CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY}",
            preserved
        )

        val deduped = CarPermissionGrantManager.mergeColonSeparatedSetting(
            "com.qiyuanq05.cube/.ToolboxAccessibilityService",
            "com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService"
        )
        assertEquals("com.qiyuanq05.cube/.ToolboxAccessibilityService", deduped)

        // Extract service component from query-services output
        val querySample = """
            priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
              com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService
        """.trimIndent()
        assertEquals(
            "com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService",
            CarPermissionGrantManager.extractServiceComponentFromOutput(querySample, "com.qiyuanq05.cube")
        )

        // Preview commands contain READ_LOGS, battery whitelist, alert window, write secure settings
        val preview = CarPermissionGrantManager.buildPreviewCommands(
            packageName = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE,
            selectedIds = CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS,
            accessibilityComponent = CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
        )
        assertTrue(preview.contains("pm grant com.qiyuanq05.cube android.permission.READ_LOGS"))
        assertTrue(preview.contains("dumpsys deviceidle whitelist +com.qiyuanq05.cube"))
        assertTrue(preview.contains("appops set com.qiyuanq05.cube SYSTEM_ALERT_WINDOW allow"))
        assertTrue(preview.contains("pm grant com.qiyuanq05.cube android.permission.WRITE_SECURE_SETTINGS"))
        assertTrue(preview.contains("pm grant com.qiyuanq05.cube android.permission.RECORD_AUDIO"))
    }

    @Test
    fun permissionGrantManagerExecutesIncrementalGrantsOverMockAdb() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val crypto = AdbCrypto(kp)
        val receivedCmds = CopyOnWriteArrayList<String>()

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            server.accept().use { sock ->
                val dis = DataInputStream(sock.getInputStream())
                val os = sock.getOutputStream()

                fun readPkt(): AdbPacket {
                    val hdr = ByteArray(24)
                    dis.readFully(hdr)
                    val p = AdbPacket.parseHeader(hdr)
                    val data = if (p.dataLength > 0) ByteArray(p.dataLength).also { dis.readFully(it) } else ByteArray(0)
                    return AdbPacket(p.command, p.arg0, p.arg1, data)
                }

                fun sendPkt(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
                    val pkt = AdbPacket(cmd, a0, a1, data)
                    os.write(pkt.headerBytes())
                    if (data.isNotEmpty()) os.write(data)
                    os.flush()
                }

                val cnxn = readPkt()
                assertEquals(AdbProtocol.A_CNXN, cnxn.command)
                sendPkt(AdbProtocol.A_CNXN, 0x01000001, 16384, "device::ro.product.model=Q05\u0000".toByteArray())

                var nextId = 300
                try {
                    while (true) {
                        val pkt = readPkt()
                        if (pkt.command == AdbProtocol.A_OPEN) {
                            val cid = pkt.arg0
                            val sid = nextId++
                            val svc = pkt.data.toString(Charsets.UTF_8).trimEnd('\u0000')
                            sendPkt(AdbProtocol.A_OKAY, sid, cid)
                            if (svc.startsWith("shell:")) {
                                val cmd = svc.removePrefix("shell:")
                                receivedCmds.add(cmd)
                                val reply = when {
                                    cmd.contains("ro.product.model") -> "M=Q05\nR=9\n"
                                    cmd == "settings get secure enabled_accessibility_services" ->
                                        "com.example.other/com.example.other.OldService\n"
                                    cmd.startsWith("settings put secure enabled_accessibility_services") ->
                                        "com.example.other/com.example.other.OldService:${CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY}\n"
                                    cmd.startsWith("dumpsys deviceidle whitelist") ->
                                        "Added: com.qiyuanq05.cube\n"
                                    else -> ""
                                }
                                if (reply.isNotEmpty()) {
                                    sendPkt(AdbProtocol.A_WRTE, sid, cid, reply.toByteArray())
                                    readPkt()
                                }
                                sendPkt(AdbProtocol.A_CLSE, sid, cid)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        try {
            TcpAdbTransport("127.0.0.1", server.localPort).use { transport ->
                AdbClient(transport, crypto).use { client ->
                    client.connect()
                    val selected = linkedSetOf(
                        CarPermissionGrantManager.ID_ACCESSIBILITY,
                        CarPermissionGrantManager.ID_BATTERY_WHITELIST,
                        CarPermissionGrantManager.ID_READ_LOGS,
                        CarPermissionGrantManager.ID_SYSTEM_ALERT_WINDOW
                    )
                    val results = CarPermissionGrantManager.executeSelectedGrants(
                        client = client,
                        packageName = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE,
                        selectedIds = selected,
                        accessibilityComponent = CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
                    )
                    assertEquals(5, results.size)
                    assertTrue("All 4 grants + READ_LOGS restart step should succeed", results.none { it.isError })
                }
            }
            assertTrue(
                "Accessibility grant must merge existing service without wiping it",
                receivedCmds.any {
                    it.contains("com.example.other/com.example.other.OldService:${CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY}") &&
                        it.contains("accessibility_enabled 1")
                }
            )
            assertTrue(receivedCmds.any { it == "dumpsys deviceidle whitelist +com.qiyuanq05.cube" })
            assertTrue(receivedCmds.any { it == "pm grant com.qiyuanq05.cube android.permission.READ_LOGS" })
            assertTrue(receivedCmds.any { it == "appops set com.qiyuanq05.cube SYSTEM_ALERT_WINDOW allow" })
            assertTrue(receivedCmds.any { it.contains("am force-stop com.qiyuanq05.cube") })
            assertTrue(
                "Factory voice list must include core Q05 packages",
                CarPermissionGrantManager.FACTORY_VOICE_PACKAGES.any { it.first == "com.iflytek.autofly.voicecoreservice" } &&
                    CarPermissionGrantManager.FACTORY_VOICE_PACKAGES.any { it.first == "com.changan.aiassist" }
            )
        } finally {
            server.close()
        }
    }


    @Test
    fun defaultConnectionModeIsUsbOnlyWithWirelessAdbHiddenUntilUnlocked() {
        val initial = InstallerUiState()
        assertEquals(ConnectionMode.USB, initial.connectionMode)
        assertFalse("Wireless ADB must stay hidden until explicitly unlocked via USB", initial.wirelessAdbUnlocked)
        assertFalse("Enable Wireless ADB dialog must start closed", initial.showEnableWirelessAdbDialog)
    }

    @Test
    fun extractPreferredIpv4PrioritizesWlanThenApThenPrivateAndIgnoresLoopbackOrPublic() {
        val wlanSample = """
            ===WLAN===
            20: wlan0    inet 192.168.43.88/24 brd 192.168.43.255 scope global wlan0
            ===AP===
            21: ap0      inet 192.168.137.1/24 scope global ap0
            ===ALL===
            1: lo        inet 127.0.0.1/8 scope host lo
            10: rmnet0   inet 100.64.12.34/24 scope global rmnet0
        """.trimIndent()
        assertEquals("192.168.43.88", AdbClient.extractPreferredIpv4(wlanSample))

        val apOnlySample = """
            ===WLAN===
            ===AP===
            21: ap0      inet 192.168.137.1/24 scope global ap0
            ===ALL===
            1: lo        inet 127.0.0.1/8 scope host lo
            9: usb0      inet 10.0.0.2/24 scope global usb0
        """.trimIndent()
        assertEquals("192.168.137.1", AdbClient.extractPreferredIpv4(apOnlySample))

        val privateFallbackSample = """
            ===WLAN===
            ===AP===
            ===ALL===
            1: lo        inet 127.0.0.1/8 scope host lo
            10: rmnet0   inet 8.8.8.8/24 scope global rmnet0
            15: eth0     inet 172.20.10.5/24 scope global eth0
        """.trimIndent()
        assertEquals("172.20.10.5", AdbClient.extractPreferredIpv4(privateFallbackSample))

        val loopbackOnlySample = """
            ===ALL===
            1: lo        inet 127.0.0.1/8 scope host lo
            10: rmnet0   inet 114.114.114.114/24 scope global rmnet0
        """.trimIndent()
        assertEquals(null, AdbClient.extractPreferredIpv4(loopbackOnlySample))
    }

    @Test
    fun cubeLanClientParseHostPortHandlesBareIpSchemesCustomPortsAndInvalid() {
        assertEquals("192.168.43.100" to 15217, CubeLanClient.parseHostPort("192.168.43.100"))
        assertEquals("192.168.43.100" to 15217, CubeLanClient.parseHostPort("http://192.168.43.100/api/info"))
        assertEquals("192.168.1.55" to 18080, CubeLanClient.parseHostPort("https://192.168.1.55:18080/"))
        assertEquals(null, CubeLanClient.parseHostPort("   "))
        assertEquals(null, CubeLanClient.parseHostPort("192.168.1.55:99999"))
        assertEquals(null, CubeLanClient.parseHostPort("192.168.1.55:abc"))
    }




    @Test
    fun logSanitizerRedactsHardwareIdsAndPiiWhilePreservingDiagnostics() {
        val dirty = listOf(
            "imei=861234567890123 ro.serialno=CA9988776655 device_serial=USB12345678 vin=LS5A2ABE1RA123456",
            "raw 861234567890123 iccid 89860123456789012345 imsi 460001234567890 mac AA:BB:CC:DD:EE:FF",
            "plate 渝A88888 mobile 13812345678 id 500101199001011234 lat=29.56301 lon=106.55156",
            "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9 email user@qq.com",
            "safe Q05 renaco=1 02:00:00:00:00:00 auto_release@auto-pai.com"
        ).joinToString("\n") { LogSanitizer.sanitizeLine(it) }

        val forbidden = listOf(
            "861234567890123", "CA9988776655", "USB12345678", "LS5A2ABE1RA123456",
            "89860123456789012345", "460001234567890", "AA:BB:CC:DD:EE:FF",
            "渝A88888", "13812345678", "500101199001011234", "29.56301", "106.55156",
            "eyJhbGciOi", "user@qq.com"
        )
        for (secret in forbidden) {
            assertFalse("Secret should be redacted: $secret in $dirty", dirty.contains(secret))
        }
        assertTrue(dirty.contains("Q05 renaco=1"))
        assertTrue(dirty.contains("02:00:00:00:00:00"))
        assertTrue(dirty.contains("auto_release@auto-pai.com"))
    }

    @Test
    fun mergeColonSeparatedSettingStripsVerifySuccessAndDeduplicates() {
        val polluted = "verify success!\ncom.incall.coreserver/.service.HardKeyService:verify success!\n" +
            "com.incall.coreserver/com.incall.coreserver.service.HardKeyService:" +
            "com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService:verify success!"
        val cleaned = CarPermissionGrantManager.mergeColonSeparatedSetting(
            polluted,
            "com.qiyuanq05.cube/.ToolboxAccessibilityService"
        )
        assertFalse("Should strip verify success!: $cleaned", cleaned.contains("verify success"))
        assertEquals(
            "com.incall.coreserver/.service.HardKeyService:com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService",
            cleaned
        )
    }

    @Test
    fun verifyBannerStrippingAndPmSuccessAndDfParsing() {
        assertEquals("", AdbClient.stripShellBanner("verify success!\n"))
        assertEquals("Success\n", AdbClient.stripShellBanner("verify success!\nSuccess\n"))
        assertEquals(
            "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]\n",
            AdbClient.stripShellBanner("verify success!\r\nFailure [INSTALL_FAILED_INSUFFICIENT_STORAGE]\r\n")
        )

        assertFalse("Banner alone must NEVER pass isPmSuccess", CarPermissionGrantManager.isPmSuccess("verify success!\n"))
        assertFalse(
            "Failure after banner must fail isPmSuccess",
            CarPermissionGrantManager.isPmSuccess("verify success!\nFailure [INSTALL_FAILED_INSUFFICIENT_STORAGE]")
        )
        assertTrue(CarPermissionGrantManager.isPmSuccess("verify success!\nSuccess\n"))
        assertTrue(CarPermissionGrantManager.isPmSuccess("Success"))

        val parsedDf = CarPermissionGrantManager.parseDfKbLine(
            "verify success!\nFilesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-1 14123456 543210 13580246 4% /data\n"
        )
        assertEquals(13580246L to 4, parsedDf)
    }

    @Test
    fun factoryVoiceDisableMutesViaSettingsWithoutComponentDisableOrPixieGone() {
        // 1. Verify UI model invariants (4 tabs, no EXPORT, exact 4 step titles, isolated Cube state)
        assertEquals(listOf(AppTab.INSTALL, AppTab.CUBE, AppTab.APPS, AppTab.COMMAND), AppTab.entries)
        assertEquals(listOf(CubeConfirmAction.INSTALL, CubeConfirmAction.GRANT), CubeConfirmAction.entries)
        assertEquals(
            listOf("APK 软件检测", "推送 APK 到车机", "安装 APK", "清理残留文件"),
            defaultPipelineSteps().map { it.title }
        )
        val initial = InstallerUiState()
        assertEquals(null, initial.selectedApk)
        assertFalse(initial.isInstallingCube)

        // 2. Verify incremental accessibility removal preserves HardKeyService and com.qiyuanq05.cube
        val stripped = CarPermissionGrantManager.removeColonSeparatedSetting(
            "verify success!\ncom.incall.coreserver/.service.HardKeyService:" +
                "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.access.service.AccessibilityServices:" +
                "com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService",
            CarPermissionGrantManager.FACTORY_VOICE_ACCESSIBILITY_COMPONENT
        )
        assertEquals(
            "com.incall.coreserver/.service.HardKeyService:com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService",
            stripped
        )

        // 3. End-to-end mock ADB verification for disable + restore (with Q05 `verify success!` banners!)
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val crypto = AdbCrypto(kp)
        val receivedCmds = CopyOnWriteArrayList<String>()

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            server.accept().use { sock ->
                val dis = DataInputStream(sock.getInputStream())
                val os = sock.getOutputStream()
                fun readPkt(): AdbPacket {
                    val hdr = ByteArray(24)
                    dis.readFully(hdr)
                    val p = AdbPacket.parseHeader(hdr)
                    val data = if (p.dataLength > 0) ByteArray(p.dataLength).also { dis.readFully(it) } else ByteArray(0)
                    return AdbPacket(p.command, p.arg0, p.arg1, data)
                }
                fun sendPkt(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
                    val pkt = AdbPacket(cmd, a0, a1, data)
                    os.write(pkt.headerBytes())
                    if (data.isNotEmpty()) os.write(data)
                    os.flush()
                }
                val cnxn = readPkt()
                assertEquals(AdbProtocol.A_CNXN, cnxn.command)
                sendPkt(AdbProtocol.A_CNXN, 0x01000001, 16384, "device::ro.product.model=Q05\u0000".toByteArray())
                var nextId = 400
                try {
                    while (true) {
                        val pkt = readPkt()
                        if (pkt.command == AdbProtocol.A_OPEN) {
                            val cid = pkt.arg0
                            val sid = nextId++
                            val svc = pkt.data.toString(Charsets.UTF_8).trimEnd('\u0000')
                            sendPkt(AdbProtocol.A_OKAY, sid, cid)
                            if (svc.startsWith("shell:")) {
                                val cmd = svc.removePrefix("shell:")
                                receivedCmds.add(cmd)
                                val reply = when {
                                    cmd.contains("ro.product.model") -> "verify success!\nM=Q05\nR=9\n"
                                    cmd == "pm list packages" || cmd == "pm list packages -u" ->
                                        "verify success!\npackage:com.iflytek.autofly.voicecoreservice\npackage:com.changan.aiassist\npackage:com.incall.apps.aiservice\n"
                                    cmd == "settings get secure enabled_accessibility_services" ->
                                        "verify success!\ncom.incall.coreserver/.service.HardKeyService:${CarPermissionGrantManager.FACTORY_VOICE_ACCESSIBILITY_COMPONENT}:com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService\n"
                                    cmd.contains("pm disable --user 0 ") ->
                                        "verify success!\nComponent {com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.AutoFlyService} new state: disabled\n"
                                    else -> "verify success!\n"
                                }
                                if (reply.isNotEmpty()) {
                                    sendPkt(AdbProtocol.A_WRTE, sid, cid, reply.toByteArray())
                                    readPkt()
                                }
                                sendPkt(AdbProtocol.A_CLSE, sid, cid)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        try {
            TcpAdbTransport("127.0.0.1", server.localPort).use { transport ->
                AdbClient(transport, crypto).use { client ->
                    client.connect()
                    val disRes = CarPermissionGrantManager.setFactoryVoiceDisabled(client, disable = true)
                    assertTrue("Disable steps should succeed without errors", disRes.none { it.isError })
                    val resRes = CarPermissionGrantManager.setFactoryVoiceDisabled(client, disable = false)
                    assertTrue("Restore steps should succeed without errors", resRes.none { it.isError })
                }
            }
            assertTrue(receivedCmds.any {
                it.contains("com.iflytek.autofly.mvwtips.switch 0") &&
                    it.contains("com.iflytek.autofly.IFLY_SPEECH_WAKE 0") &&
                    it.contains("com.iflytek.autofly.ONESHOT 0")
            })
            assertTrue("Must stop active speech listening via AutoFlyService stopSr", receivedCmds.any {
                it.contains("com.iflytek.autofly.AutoFlyService") && it.contains("Operation stopSr")
            })
            assertTrue("Must force-stop stale voice process to clear old PGSWindow memory state", receivedCmds.any {
                it.contains("am force-stop com.iflytek.autofly.voicecoreservice")
            })
            assertFalse(
                "Must NEVER send PixieService operation=GONE: PGSWindow.enable=false makes Launcher switch force-show hints and flash",
                receivedCmds.any { it.contains("--es operation GONE") }
            )
            assertFalse(
                "Android 9 shell cannot change component state; must not call component-level pm disable",
                receivedCmds.any {
                    it.contains("pm disable --user 0 com.iflytek.autofly.") ||
                        it.contains("pm disable --user 0 com.incall.apps.aiservice/") ||
                        it.contains("pm disable com.iflytek.autofly.") ||
                        it.contains("pm disable com.incall.apps.aiservice/")
                }
            )
            assertFalse(
                "Must not call component-level pm enable either (shell SecurityException on non-testOnly package)",
                receivedCmds.any {
                    it.contains("pm enable --user 0 com.iflytek.autofly.voicecoreservice/") ||
                        it.contains("pm enable --user 0 com.incall.apps.aiservice/") ||
                        it.contains("pm enable com.iflytek.autofly.voicecoreservice/") ||
                        it.contains("pm enable com.incall.apps.aiservice/")
                }
            )
            assertFalse(
                "Must NOT call hanging pm uninstall -k --user 0 on Q05 persistent system packages",
                receivedCmds.any { it.contains("pm uninstall -k --user 0") }
            )
            assertFalse(
                "Must NOT run whole-package pm disable-user on persistent voicecoreservice / aiservice",
                receivedCmds.any {
                    it.contains("pm disable-user --user 0 com.iflytek.autofly.voicecoreservice") ||
                        it.contains("pm disable-user --user 0 com.incall.apps.aiservice")
                }
            )
            assertTrue(receivedCmds.any { it.contains("pm disable-user --user 0 com.changan.aiassist") })
            assertTrue(receivedCmds.any { it.contains("SystemUIActionShowVoice") && it.contains("false") })
            assertTrue(receivedCmds.any { it.contains("com.iflytek.autofly.elf.PixieService") && it.contains("--es operation VISIBLE") })
            assertTrue(receivedCmds.any { it.contains("com.iflytek.autofly.mvwtips.switch 1") })
        } finally {
            server.close()
        }
    }

    @Test
    fun newFeaturesChineseNamesAudioCatalogInstallPermAndBleDefaultOff() {
        // 1. Q05 Chinese app names & live ===LABELS=== overlay
        val snapshotRaw = """
            ===THIRD===
            package:com.custom.musicplayer
            ===SYSTEM===
            package:com.incall.apps.softmanager
            package:com.incall.apps.vehiclesetting
            ===DISABLED===
            ===POLICY===
            null
            ===LABELS===
            {"com.custom.musicplayer":"自定义车机音乐"}
        """.trimIndent()
        val snap = CarAppManager.parseSnapshotOutput(snapshotRaw)
        assertEquals("升级更新 (FOTA系统升级)", snap.apps.first { it.packageName == "com.incall.apps.softmanager" }.displayName)
        assertEquals("车辆中心", snap.apps.first { it.packageName == "com.incall.apps.vehiclesetting" }.displayName)
        assertEquals("自定义车机音乐", snap.apps.first { it.packageName == "com.custom.musicplayer" }.displayName)

        // 2. REQUEST_INSTALL_PACKAGES in both CUBE_ALL_DECLARED_IDS and CATOOL_RECOMMENDED_IDS
        assertTrue(CarPermissionGrantManager.ID_REQUEST_INSTALL_PACKAGES in CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS)
        assertTrue(CarPermissionGrantManager.ID_REQUEST_INSTALL_PACKAGES in CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS)
        val preview = CarPermissionGrantManager.buildPreviewCommands(
            packageName = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE,
            selectedIds = CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS
        )
        assertTrue(preview.contains("appops set com.qiyuanq05.cube REQUEST_INSTALL_PACKAGES allow"))

        // 3. System update freeze target includes Q05 IncallFota (com.incall.apps.softmanager)
        assertTrue(CarPermissionGrantManager.SYSTEM_UPDATE_PACKAGES.any { it.first == "com.incall.apps.softmanager" })

        // 4. Unified 29-category audio catalog matches 启源魔方 SoundLibraryManager
        assertEquals(29, AudioCategoryCatalog.CATEGORIES.size)
        assertEquals("/音效/行人提醒", AudioCategoryCatalog.findById("avas").displayFolderPath)
        assertEquals("/音效/智能播报/主驾车门", AudioCategoryCatalog.findById("door_fl").displayFolderPath)
        assertTrue(AudioCategoryCatalog.isSupportedAudioFileName("demo.mp3"))
        assertTrue(AudioCategoryCatalog.isSupportedAudioFileName("ring.WAV"))
        assertFalse(AudioCategoryCatalog.isSupportedAudioFileName("app.apk"))

        // 5. BLE clipboard defaults strictly OFF; push mode defaults to APK
        val initUi = InstallerUiState()
        assertFalse("Bluetooth clipboard must default to OFF", initUi.bleClipboardEnabled)
        assertEquals(PushContentMode.APK, initUi.pushContentMode)
    }
}
