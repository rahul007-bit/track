package app.track.app.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Guards every compiled app method against the JVM local-variable count that
 * broke TransactionsScreen on a real device.
 *
 * AGP 9.5.3's D8 emitted a bad register for `reviewPromptCount > 0` once the
 * method grew past 255 DEX registers: the class had 327 JVM locals, was dexed
 * to 300 registers, and D8 turned `if-lez v257` into `if-lez v1` where `v1`
 * still held a LazyListState (ART then threw VerifyError). The 0.5.4 build
 * already sat at 324 JVM locals / 296 DEX registers and only happened to use
 * parameters below register 256 in narrow instructions.
 *
 * Keep every method at or below 200 JVM locals. Observed DEX register counts
 * stay near or below that number (HomeScreen 178 -> 199, TrackRoot 200 -> 184),
 * leaving a wide margin below the 255-register addressing boundary and far
 * from the 300-register method that miscompiled.
 */
class CompiledMethodLocalsTest {

    @Test
    fun `compiled app methods stay within the safe locals limit`() {
        val root = File(System.getProperty("user.dir").orEmpty())
        val intermediates = File(root, "build/intermediates")
        val classRoots = intermediates.walkTopDown()
            .filter { dir ->
                dir.isDirectory &&
                    File(dir, "app/track/app/ui/TransactionsScreenKt.class").isFile
            }
            .toList()
        assertTrue(
            classRoots.isNotEmpty(),
            "No compiled app classes found under ${intermediates.absolutePath}; " +
                "run a compile/test task that builds the app classes first.",
        )

        val overLimit = mutableListOf<String>()
        val checkedClasses = mutableSetOf<String>()
        var maxLocals = 0
        var maxOwner = ""
        var methodCount = 0

        for (classRoot in classRoots) {
            classRoot.walkTopDown()
                .filter { it.isFile && it.extension == "class" }
                .forEach { file ->
                    val parsed = parseClassFile(file)
                    checkedClasses += parsed.name
                    for (method in parsed.methods) {
                        methodCount++
                        if (method.maxLocals > maxLocals) {
                            maxLocals = method.maxLocals
                            maxOwner = "${parsed.name}.${method.name}"
                        }
                        if (method.maxLocals > MAX_METHOD_LOCALS) {
                            overLimit += "${parsed.name}.${method.name}${method.descriptor} " +
                                "max_locals=${method.maxLocals}"
                        }
                    }
                }
        }

        assertTrue(checkedClasses.size > 100, "Expected to scan compiled app classes, saw ${checkedClasses.size}")
        for (required in REQUIRED_CLASSES) {
            assertTrue(
                required in checkedClasses,
                "Guard did not scan $required; compiled classes root may have moved.",
            )
        }
        assertTrue(methodCount > 1000, "Expected to scan compiled app methods, saw $methodCount")
        assertTrue(
            overLimit.isEmpty(),
            "Methods exceed ${MAX_METHOD_LOCALS} JVM locals (max=$maxLocals in $maxOwner):\n" +
                overLimit.sortedDescending().joinToString("\n"),
        )
    }

    private data class MethodEntry(
        val name: String,
        val descriptor: String,
        val maxLocals: Int,
    )

    private data class ClassEntry(
        val name: String,
        val methods: List<MethodEntry>,
    )

    private fun parseClassFile(file: File): ClassEntry {
        val bytes = file.readBytes()
        var offset = 0
        fun u1(): Int = bytes[offset++].toInt() and 0xFF
        fun u2(): Int {
            val value = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            offset += 2
            return value
        }
        fun u4(): Int {
            val value = ((bytes[offset].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
            offset += 4
            return value
        }
        fun skip(count: Int) {
            offset += count
        }

        require(u4() == 0xCAFEBABE.toInt()) { "Not a class file: $file" }
        u2()
        u2()
        val constantCount = u2()
        val utf8 = arrayOfNulls<String>(constantCount)
        val classNameIndex = IntArray(constantCount)
        var index = 1
        while (index < constantCount) {
            when (val tag = u1()) {
                1 -> {
                    val length = u2()
                    utf8[index] = String(bytes, offset, length, Charsets.UTF_8)
                    offset += length
                }
                3, 4 -> skip(4)
                5, 6 -> {
                    skip(8)
                    index++
                }
                7 -> classNameIndex[index] = u2()
                8, 16, 19, 20 -> skip(2)
                9, 10, 11, 12, 17, 18 -> skip(4)
                15 -> skip(3)
                else -> error("Unknown constant pool tag $tag in $file")
            }
            index++
        }

        u2() // access flags
        val thisClass = u2()
        u2() // super class
        val interfaces = u2()
        skip(2 * interfaces)

        fun skipMember() {
            u2()
            u2()
            u2()
            val attributes = u2()
            repeat(attributes) {
                u2()
                val length = u4()
                skip(length)
            }
        }

        val fields = u2()
        repeat(fields) { skipMember() }

        val methodCount = u2()
        val methods = ArrayList<MethodEntry>(methodCount)
        repeat(methodCount) {
            u2() // access
            val name = utf8[u2()].orEmpty()
            val descriptor = utf8[u2()].orEmpty()
            val attributes = u2()
            var maxLocals = -1
            repeat(attributes) {
                val attributeName = utf8[u2()].orEmpty()
                val length = u4()
                val end = offset + length
                if (attributeName == "Code") {
                    u2() // max_stack
                    maxLocals = u2()
                }
                offset = end
            }
            if (maxLocals >= 0) {
                methods += MethodEntry(name, descriptor, maxLocals)
            }
        }

        val name = utf8[classNameIndex[thisClass]].orEmpty().replace('/', '.')
        return ClassEntry(name, methods)
    }

    private companion object {
        const val MAX_METHOD_LOCALS = 200

        val REQUIRED_CLASSES = listOf(
            "app.track.app.MainActivityKt",
            "app.track.app.ui.TransactionsScreenKt",
            "app.track.app.ui.HomeScreenKt",
            "app.track.app.ui.SettingsScreenKt",
            "app.track.app.ui.SummaryCardContentKt",
            "app.track.app.ui.split.SplitHomeScreenKt",
            "app.track.app.ui.split.SplitGroupScreenKt",
        )
    }
}
