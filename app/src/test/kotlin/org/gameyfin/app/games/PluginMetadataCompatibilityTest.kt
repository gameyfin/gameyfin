package org.gameyfin.app.games

import org.gameyfin.pluginapi.gamemetadata.GameMetadata
import org.gameyfin.pluginapi.gamemetadata.Platform
import org.junit.jupiter.api.Test
import kotlin.test.*

class PluginMetadataCompatibilityTest {
    @Test
    fun `old constructor and default copy JVM entry points remain callable`() {
        // These descriptors are the entry points emitted by Kotlin for the previous 18-field API.
        val oldConstructor = GameMetadata::class.java.constructors.single { it.parameterCount == 20 }
        val arguments = arrayOfNulls<Any>(20)
        arguments[0] = "legacy-id"
        arguments[1] = "Legacy title"
        arguments[18] = -4 // Default every parameter except originalId and title.
        val legacy = oldConstructor.newInstance(*arguments) as GameMetadata
        assertEquals("legacy-id", legacy.originalId)
        assertEquals("Legacy title", legacy.title)
        assertNull(legacy.series)

        val current = GameMetadata("new-id", "Current", platforms = setOf(Platform.PC_MICROSOFT_WINDOWS), series = setOf("Series"))
        val oldCopy = GameMetadata::class.java.methods.single { it.name == "copy\$default" && it.parameterCount == 21 }
        val copyArguments = arrayOfNulls<Any>(21)
        copyArguments[0] = current
        copyArguments[19] = -1
        val copied = oldCopy.invoke(null, *copyArguments) as GameMetadata
        assertEquals(current, copied)
        assertEquals(setOf("Series"), current.copy(title = "Changed").series)
        assertEquals(setOf("New series"), current.copy(series = setOf("New series")).series)
    }
}
