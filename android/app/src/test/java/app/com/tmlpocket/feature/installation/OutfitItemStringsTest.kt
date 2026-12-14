package app.com.tmlpocket.feature.installation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutfitItemStringsTest {
    @Test fun nestedAndCommentedHjson() {
        val table = OutfitItemStrings()
        table.parse("Localization/zh-Hans_Mods.Demo.hjson", """
            Items: {
                Feather: {
                    // DisplayName: old
                    DisplayName: 羽毛
                    Tooltip:
                        '''
                        说明第一行
                        说明第二行
                        '''
                }
            }
            NPCs: {
                Feather: {
                    DisplayName: ignored
                }
            }
        """.trimIndent())
        assertEquals("羽毛" to "说明第一行\n说明第二行", table.values["feather"])
    }

    @Test fun prefixAndDottedKeys() {
        val table = OutfitItemStrings()
        table.parse("Localization/en-US_Mods.Demo.Items.hjson", """{"Gem":{"DisplayName":"Gem", "Tooltip":"one\ntwo"}}""")
        assertEquals("Gem" to "one\ntwo", table.values["gem"])
        table.parse("Localization/en-US.hjson", "Mods.Demo.Items.Stone.DisplayName: Stone")
        assertEquals("Stone" to "", table.values["stone"])
    }

    @Test fun independentPackSeparatesSameItemAcrossMods() {
        val table = OutfitItemStrings()
        val enabled = setOf("calamitymod", "demo", "pack")
        table.parse("Localization/zh-Hans.hjson", """
            Mods: {
                CalamityMod: { Items: { Gem: { DisplayName: "灾厄宝石" } } }
                Demo.Items.Gem.DisplayName: 另一颗宝石
                Disabled.Items.Gem.Tooltip: 不应读取
                Pack.Items.Gem.Tooltip: 包内物品
                CalamityMod.NPCs.Gem.DisplayName: NPC
            }
            Items.Gem.Tooltip: 没有目标
        """.trimIndent(), "pack", enabled)
        table.parse("Localization/zh-Hans_Mods.CalamityMod.Items.hjson", "Gem.Tooltip: 仅灾厄", "pack", enabled)
        assertEquals("灾厄宝石" to "仅灾厄", table.overrideFor("CalamityMod", "Gem"))
        assertEquals("另一颗宝石" to "", table.overrideFor("demo", "Gem"))
        assertEquals(null, table.overrideFor("disabled", "Gem"))
        assertEquals(null, table.overrideFor("pack", "Gem"))
        assertTrue(table.values.isEmpty())
    }

    @Test fun splitPathsAndDottedKeysCombineByField() {
        val table = OutfitItemStrings()
        val enabled = setOf("calamitymod", "pack")
        table.parse("Localization/zh-Hans/Mods.CalamityMod/Items.hjson", "Gem_2.DisplayName: 蓝宝石", "pack", enabled)
        table.parse("Localization/zh-Hans_Mods.CalamityMod.hjson", "Items.Gem_2.Tooltip: 蓝色", "pack", enabled)
        table.parse("Localization/zh-Hans.hjson", "Mods.CalamityMod.Items.Gem_3.DisplayName: 红宝石", "pack", enabled)
        assertEquals("蓝宝石" to "蓝色", table.overrideFor("calamitymod", "gem_2"))
        assertEquals("红宝石" to "", table.overrideFor("calamitymod", "gem_3"))
    }

    @Test fun calamityCategoryFoldersAndNestedKeysKeepTheLeafItem() {
        val table = OutfitItemStrings()
        val enabled = setOf("calamitymod", "pack")
        table.parse("Localization/zh-Hans_Mods.CalamityMod.Items.Weapons.Summon.hjson",
            """UniverseSplitter: { DisplayName: "宇宙分裂者" }""", "pack", enabled)
        table.parse("Localization/zh-Hans/Mods.CalamityMod.Items.hjson",
            """Weapons: { Summon: { UniverseSplitter: { Tooltip: "说明" } } }""", "pack", enabled)
        assertEquals("宇宙分裂者" to "说明", table.overrideFor("CalamityMod", "UniverseSplitter"))
        assertEquals(null, table.overrideFor("CalamityMod", "Summon"))
    }

    @Test fun ownStringsCannotBorrowFromOtherModsAndFallbackIsPerField() {
        val table = OutfitItemStrings()
        table.parse("zh-Hans_Mods.Demo.Items.hjson", "Gem.DisplayName: 宝石", "demo")
        table.parse("zh-Hans_Mods.Other.Items.hjson", "Gem.Tooltip: 别人的简介", "demo")
        val own = table.values["gem"]
        val english = "Gem" to "Original"
        assertEquals("宝石" to "Original", OutfitItemStrings.merge(own, english))
        val merged = OutfitItemStrings.merge("" to "独立译文", own)
        assertEquals("宝石" to "独立译文", OutfitItemStrings.merge(merged, english))
        assertEquals(english, OutfitItemStrings.merge(null, english))
    }

    @Test fun incompleteAndOverNestedDoNotBecomeItems() {
        val table = OutfitItemStrings()
        table.parse("en-US_Mods.Demo.Items.hjson", "Stone.Tooltip: '''unterminated")
        table.parse("en-US_Mods.Demo.Items.hjson", "a: {".repeat(50) + "Stone.DisplayName: ignored")
        assertTrue(table.values.isEmpty())
    }
}
