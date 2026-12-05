// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.core.data.local

import com.jellyscope.core.domain.model.AppColorThemeId
import com.jellyscope.core.domain.model.LibraryInnerView
import com.jellyscope.core.domain.model.LibrarySortBy
import com.jellyscope.core.domain.model.LibrarySortOrder
import com.jellyscope.core.domain.model.TileSizeId
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmFileSettingsStoresTest {
    private lateinit var tempDir: Path

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("jellyscope-settings-store-test")
    }

    @AfterTest
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun themePictureInPictureAndPlayerClockPersistAcrossStoreInstances() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val preferences = JvmFilePreferencesStore(file)

            val themeStore = JvmFileAppThemeStore(preferences)
            val pipStore = JvmFilePictureInPictureStore(preferences)
            val clockStore = JvmFilePlayerClockStore(preferences)

            assertEquals(AppColorThemeId.Ember, themeStore.theme.value)
            assertTrue(pipStore.enabled.value)
            assertTrue(clockStore.enabled.value)

            themeStore.setTheme(AppColorThemeId.Midnight)
            pipStore.setEnabled(false)
            clockStore.setEnabled(false)

            val restoredPreferences = JvmFilePreferencesStore(file)
            assertEquals(AppColorThemeId.Midnight, JvmFileAppThemeStore(restoredPreferences).theme.value)
            assertFalse(JvmFilePictureInPictureStore(restoredPreferences).enabled.value)
            assertFalse(JvmFilePlayerClockStore(restoredPreferences).enabled.value)
        }

    @Test
    fun unknownThemeFallsBackToEmber() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            JvmFilePreferencesStore(file).writeString("app_theme.color", "Unknown")

            val store = JvmFileAppThemeStore(JvmFilePreferencesStore(file))

            assertEquals(AppColorThemeId.Ember, store.theme.value)
        }

    @Test
    fun tileSizePersistsAcrossStoreInstances() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val preferences = JvmFilePreferencesStore(file)
            val store = JvmFileTileSizeStore(preferences)

            assertEquals(TileSizeId.Medium, store.tileSize.value)
            store.setTileSize(TileSizeId.Large)

            val restored = JvmFileTileSizeStore(JvmFilePreferencesStore(file))
            assertEquals(TileSizeId.Large, restored.tileSize.value)
        }

    @Test
    fun verboseLogcatDefaultsOffAndPersistsAcrossStoreInstances() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val store = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))

            assertFalse(store.verboseLogcatEnabled.value)
            store.setVerboseLogcatEnabled(true)

            val restored = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))
            assertTrue(restored.verboseLogcatEnabled.value)
        }

    @Test
    fun logCollectionDefaultsOffRejectsInvalidTextAndPersistsExplicitValues() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val store = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))

            assertFalse(store.enabled.value)
            store.setEnabled(true)

            assertTrue(store.enabled.value)
            val restored = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))
            assertTrue(restored.enabled.value)

            restored.setEnabled(false)
            assertFalse(
                JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file)).enabled.value,
            )

            val invalidFile = tempDir.resolve("invalid-preferences.json").toFile()
            JvmFilePreferencesStore(invalidFile).writeString("log_collection.enabled", "invalid")

            assertFalse(JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(invalidFile)).enabled.value)
        }

    @Test
    fun failedLogCollectionReplacementLeavesThePublishedStateUnchanged() =
        runTest {
            val blockedParent = tempDir.resolve("blocked-parent").toFile()
            val file = blockedParent.resolve("preferences.json")
            val store = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))
            blockedParent.writeText("not a directory")

            assertFalse(store.enabled.value)
            assertFailsWith<Exception> { store.setEnabled(true) }
            assertFalse(store.enabled.value)
        }

    @Test
    fun unreadablePreferencesRejectMutationsUntilRecoveryAndPreserveUnrelatedKeys() =
        runTest {
            val path = Files.createDirectory(tempDir.resolve("preferences.json"))
            val file = path.toFile()
            val preferences = JvmFilePreferencesStore(file)
            val logStore = JvmFileLogCollectionPreferenceStore(preferences)
            val gridStore = JvmFileGridSortStore(preferences)

            assertFalse(logStore.enabled.value)
            assertFailsWith<IOException> { logStore.setEnabled(true) }
            assertFailsWith<IOException> { gridStore.clearServerScoped("server-a") }
            assertFalse(logStore.enabled.value)
            assertTrue(Files.isDirectory(path))

            Files.delete(path)
            JvmFilePreferencesStore(file).writeStrings(
                mapOf(
                    "app_theme.color" to AppColorThemeId.Ocean.name,
                    "grid_sort.server-a:resume" to "DateCreated",
                    "grid_sort.server-b:next-up" to "SortName",
                ),
            )

            gridStore.clearServerScoped("server-a")
            assertNull(gridStore.savedSort("server-a:resume"))
            assertEquals("SortName", gridStore.savedSort("server-b:next-up"))
            logStore.setEnabled(true)
            assertTrue(logStore.enabled.value)

            val restored = JvmFilePreferencesStore(file)
            assertEquals(AppColorThemeId.Ocean, JvmFileAppThemeStore(restored).theme.value)
            assertTrue(JvmFileLogCollectionPreferenceStore(restored).enabled.value)
            assertNull(JvmFileGridSortStore(restored).savedSort("server-a:resume"))
            assertEquals("SortName", JvmFileGridSortStore(restored).savedSort("server-b:next-up"))
        }

    @Test
    fun playbackInfoAtStartDefaultsOffAndPersistsAcrossStoreInstances() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val store = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))

            assertFalse(store.playbackInfoAtStartEnabled.value)
            store.setPlaybackInfoAtStartEnabled(true)

            val restored = JvmFileLogCollectionPreferenceStore(JvmFilePreferencesStore(file))
            assertTrue(restored.playbackInfoAtStartEnabled.value)
        }

    @Test
    fun unknownTileSizeFallsBackToMedium() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            JvmFilePreferencesStore(file).writeString("tile_size.value", "Unknown")

            val store = JvmFileTileSizeStore(JvmFilePreferencesStore(file))

            assertEquals(TileSizeId.Medium, store.tileSize.value)
        }

    @Test
    fun libraryAndGridSortPersistAndClearByServer() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val preferences = JvmFilePreferencesStore(file)
            val libraryStore = JvmFileLibrarySortStore(preferences)
            val gridStore = JvmFileGridSortStore(preferences)

            libraryStore.setSort("server-a:library-1", LibrarySortBy.DateCreated, LibrarySortOrder.Descending)
            libraryStore.setSort("server-b:library-2", LibrarySortBy.Name, LibrarySortOrder.Ascending)
            gridStore.setSort("server-a:resume", "DateCreated")
            gridStore.setSort("server-b:next-up", "SortName")

            libraryStore.clearServerScoped("server-a")
            gridStore.clearServerScoped("server-a")

            val restoredPreferences = JvmFilePreferencesStore(file)
            val restoredLibraryStore = JvmFileLibrarySortStore(restoredPreferences)
            val restoredGridStore = JvmFileGridSortStore(restoredPreferences)

            assertNull(restoredLibraryStore.savedSort("server-a:library-1"))
            assertNull(restoredGridStore.savedSort("server-a:resume"))
            assertEquals(
                SavedLibrarySort(
                    sortBy = LibrarySortBy.Name,
                    sortOrder = LibrarySortOrder.Ascending,
                ),
                restoredLibraryStore.savedSort("server-b:library-2"),
            )
            assertEquals("SortName", restoredGridStore.savedSort("server-b:next-up"))
        }

    @Test
    fun malformedLibrarySortFallsBackToNull() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            JvmFilePreferencesStore(file).writeString("library_sort.server-a:library-1", "Unknown:Descending")

            val store = JvmFileLibrarySortStore(JvmFilePreferencesStore(file))

            assertNull(store.savedSort("server-a:library-1"))
        }

    @Test
    fun libraryViewPreferencePersistsAndClearsByServer() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            val store = JvmFileLibraryViewPreferencesStore(JvmFilePreferencesStore(file))

            assertTrue(store.rememberLastView.value)
            store.setRememberLastView(false)
            store.setSavedView("server-a:user:library-1", LibraryInnerView.Genres)
            store.setSavedView("server-b:user:library-2", LibraryInnerView.Collections)
            store.clearServerScoped("server-a")

            val restored = JvmFileLibraryViewPreferencesStore(JvmFilePreferencesStore(file))
            assertFalse(restored.rememberLastView.value)
            assertNull(restored.savedView("server-a:user:library-1"))
            assertEquals(LibraryInnerView.Collections, restored.savedView("server-b:user:library-2"))
        }

    @Test
    fun corruptFileFallsBackAndCanBeOverwritten() =
        runTest {
            val file = tempDir.resolve("preferences.json").toFile()
            Files.writeString(file.toPath(), "{", StandardCharsets.UTF_8)
            val themeStore = JvmFileAppThemeStore(JvmFilePreferencesStore(file))

            assertEquals(AppColorThemeId.Ember, themeStore.theme.value)

            themeStore.setTheme(AppColorThemeId.Ocean)

            assertEquals(AppColorThemeId.Ocean, JvmFileAppThemeStore(JvmFilePreferencesStore(file)).theme.value)
        }
}
