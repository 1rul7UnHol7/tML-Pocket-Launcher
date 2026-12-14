package app.com.tmlpocket.feature.launcher.ui

import java.text.Normalizer

/** Match whole names only. Keep add-ons and unknown search terms intact. */
internal object WorkshopModNames {
    private fun key(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase().filterNot(Char::isWhitespace)

    private val byAlias = buildMap<String, String> {
        fun register(title: String, vararg names: String) {
            for (name in names) put(key(name), title)
        }
        register("Calamity Mod", "灾厄", "灾厄模组", "灾厄本体", "灾厄mod", "災厄")
        register("Calamity Mod Music", "灾厄音乐", "灾厄音乐包", "灾厄模组音乐")
        register("Calamity: Wrath of the Gods", "灾厄：众神之怒", "众神之怒", "灾厄众神之怒")
        register("Calamity Mod Infernum Mode", "灾厄炼狱模式", "炼狱", "灾厄炼狱", "炼狱模式")
        register("Infernum Mode Music", "炼狱音乐", "炼狱模式音乐")
        register("Catalyst Mod", "催化剂", "灾厄催化剂")
        register("Calamity Overhaul", "灾厄大修")
        register("Calamity's Vanities", "灾厄时装", "灾厄虚荣")
        register("Hunt of the Old God", "旧神之猎", "猎杀旧神")
        register("Thorium Mod", "瑟银", "瑟银模组")
        register("Spirit Mod", "魂灵", "魂灵模组")
        register("The Stars Above", "星海苍穹", "星辰之上")
        register("Mod of Redemption", "救赎", "救赎模组")
        register("Starlight River", "星光之河", "星光河流")
        register("Fargo's Souls Mod", "法狗魂石", "法狗", "法狗魂石模组", "法狗魂", "永恒模式", "fargo魂石")
        register("Fargo's Mutant Mod", "法狗突变体", "法狗突变", "法狗突变体模组")
        register("Fargo's Souls DLC", "法狗魂石DLC", "法狗联动")
        register("Magic Storage", "魔法存储", "魔法储存", "魔存", "魔法仓库")
        register("Recipe Browser", "合成表", "配方浏览器", "合成表浏览器", "合成查询")
        register("Boss Checklist", "Boss清单", "boss列表", "boss图鉴", "首领清单", "头目清单")
        register("Ore Excavator", "矿石挖掘机", "连锁挖矿", "连锁采矿", "一键挖矿")
        register("Quality of Terraria", "更好的体验", "更好体验", "更好的游戏体验")
        register("AlchemistNPC Lite", "炼金术士轻量版", "炼金术士", "炼金术师", "炼金npc")
        register("LuiAFK Reborn", "露易丝重生", "露易丝", "露易斯")
        register("Cheat Sheet", "作弊小抄", "作弊表", "小抄")
        register("HERO's Mod", "英雄模组", "英雄模组工具", "英雄mod")
        register("WeaponOut", "武器展示", "武器外显")
        register("Wing Slot Extra", "额外翅膀栏", "翅膀栏", "翅膀槽")
        register("Census", "人口普查", "人口统计")
        register("Auto Trash", "自动垃圾桶", "自动丢弃")
        register("Better Zoom", "更好的缩放", "更好缩放")
        register("Boss Cursor", "Boss光标", "boss指针")
        register("Terraria Overhaul", "泰拉瑞亚大修", "泰拉大修")
        register("Subworld Library", "子世界库", "子世界前置")
        register("Luminance", "流明", "流明库")
        register("Lights and Shadows", "光影", "光与影")
        register("Vitality Mod", "活力模组", "活力")
    }

    fun search(input: String): String = byAlias[key(input)] ?: input
}
