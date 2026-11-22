package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.RegexScript
import com.ai.assistance.operit.data.model.RegexScripts
import org.junit.Assert.*
import org.junit.Test

class RegexScriptsTest {
    private fun script(id:String,placement:String="user_input",find:String="咖啡",replace:String="茶",sort:Int=0,disabled:Boolean=false)=
        RegexScript(id,"role","space",null,"脚本 $id",find,replace,placement,disabled,sort)

    @Test fun userPlacementOnlyAppliesMatchingScriptsInSortOrder() {
        val scripts=listOf(script("b",replace="拿铁",sort=2),script("a",replace="红茶",sort=1),
            script("off",replace="抹茶",disabled=true),script("out",placement="ai_output",replace="错误"))
        assertEquals("红茶",RegexScripts.apply("咖啡",scripts,"user_input"))
        // ai_output 侧只应用属于该位置的脚本；"out" 正是 ai_output 脚本。
        assertEquals("错误",RegexScripts.apply("咖啡",scripts,"ai_output"))
    }

    @Test fun groupReferencesAndSequentialScriptsCompose() {
        val scripts=listOf(script("s1",find="(雨)(季)",replace="$2$1"),script("s2",find="季雨",replace="梅雨",sort=1))
        assertEquals("梅雨来了",RegexScripts.apply("雨季来了",scripts,"user_input"))
    }

    @Test fun noMatchLeavesTextUnchangedAndEmptyListIsIdentity() {
        assertEquals("原文",RegexScripts.apply("原文",listOf(script("s")),"user_input"))
        assertEquals("原文",RegexScripts.apply("原文",emptyList(),"user_input"))
    }

    @Test fun validateRejectsBadPatternsAndBounds() {
        fun invalid(block:()->Unit){try{block();fail("invalid script accepted")}catch(_:IllegalArgumentException){}}
        invalid{RegexScripts.validate("名","[","替换","user_input",0,null)}
        invalid{RegexScripts.validate("","咖啡","茶","user_input",0,null)}
        invalid{RegexScripts.validate("名","咖啡","茶","both",0,null)}
        invalid{RegexScripts.validate("名","咖啡","茶","user_input",1001,null)}
        invalid{RegexScripts.validate("名","x".repeat(RegexScripts.FIND_LIMIT+1),"茶","user_input",0,null)}
        invalid{RegexScripts.validate("名","咖啡","文".repeat(RegexScripts.REPLACE_LIMIT+1),"user_input",0,null)}
        RegexScripts.validate("名","咖啡","茶","user_input",0,null)
        RegexScripts.validate("名","咖啡","茶","ai_output",0,"chat-a")
    }
}
