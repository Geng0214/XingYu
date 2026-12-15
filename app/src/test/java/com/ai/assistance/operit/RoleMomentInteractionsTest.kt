package com.ai.assistance.operit

import com.ai.assistance.operit.api.chat.*
import com.ai.assistance.operit.api.chat.llmprovider.AIService
import com.ai.assistance.operit.api.chat.llmprovider.ChatStreamEvent
import com.ai.assistance.operit.data.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RoleMomentInteractionsTest {
    private val post = RoleMoment("post", "owner", "room", MomentAuthor.USER, "周末看星星吗？", true, 10)
    private val role = RoleEntity("actor", "小星", "喜欢天文", spaceId = "actor-space", userPersona = "私聊专属资料")
    private val config = ModelConfigData("config", "测试", "测试", "https://example.com/v1", "model", 60, "ref")
    private val source = RoleMomentDraftSource(role, config, 3)
    private val participant = RoleMomentParticipant(post.id, role.id, role.spaceId, true, true)
    private val root = RoleMomentComment("root", post.id, "几点出发？", 12)
    private val child = RoleMomentComment("child", post.id, "八点", 15, role.id, role.spaceId, root.id)
    private val other = RoleMomentComment("other", post.id, "无关的另一条评论", 13)
    private val thread = RoleMomentThread(post, listOf(other, child, root), listOf(participant))

    @Test fun repliesFollowTheirOwnParentEvenWhenOtherThreadsAreNewer() {
        val nested = RoleMomentComment("nested", post.id, "好呀", 16, parentCommentId = child.id)
        val sibling = root.copy(id = "sibling", parentCommentId = root.id, createdAt = 15)
        val rows = momentCommentRows(post.id, listOf(nested, sibling) + thread.comments)
        assertEquals(listOf(root, child, nested, sibling, other), rows.map { it.comment })
        assertEquals(listOf(0, 1, 2, 1, 0), rows.map { it.depth })
        assertEquals(child, rows[2].parent)
        assertEquals(role.scope(), rows[2].parent?.authorScope())
    }

    @Test fun archiveRequiresMatchingMembershipAndAnAcyclicTreeWithinOnePost() {
        fun validate(comments: List<RoleMomentComment>) {
            validateMomentInteractions(
                setOf(post.id, "other-post"), setOf(post.owner(), role.scope()),
                listOf(participant.copy(visible = false)), comments
            )
        }
        validate(thread.comments)
        assertThrows(IllegalArgumentException::class.java) { validate(listOf(child)) }
        assertThrows(IllegalArgumentException::class.java) { validate(listOf(child, root.copy(parentCommentId = child.id))) }
        assertThrows(IllegalArgumentException::class.java) { validate(listOf(child, root.copy(momentId = "other-post"))) }
        assertThrows(IllegalArgumentException::class.java) { validate(listOf(root, child.copy(spaceId = post.spaceId))) }
        assertThrows(IllegalArgumentException::class.java) { child.copy(roleId = null) }
        assertThrows(IllegalArgumentException::class.java) { child.copy(parentCommentId = child.id) }
    }

    @Test fun previewAndPromptContainOnlyChosenInteractionAndSelectedRole() {
        val response = MomentResponse(post.owner(), post, thread.audience(), null, MomentTrigger.Comment(root, null))
        val request = RoleMomentDraftRequest(source, response)
        val snapshot = request.snapshot()
        assertEquals(role.scope(), snapshot.scope)
        assertEquals(listOf(PromptTurn("system", request.instruction), PromptTurn("user", request.content)), snapshot.turns)
        assertTrue(snapshot.tools.isEmpty())
        assertTrue(request.content.contains(post.content))
        assertTrue(request.content.contains(root.content))
        assertTrue(request.content.contains(role.prompt))
        assertFalse(request.content.contains(other.content))
        assertFalse(request.content.contains(role.userPersona))
        assertFalse(request.content.contains(role.spaceId))
        assertFalse(request.content.contains("点了赞"))
        assertEquals(root.id, response.parentId)
        assertTrue(response.matches(thread, role.scope()))
        assertFalse(response.matches(thread.copy(comments = listOf(other)), role.scope()))
        assertFalse(response.matches(thread.copy(participants = listOf(participant.copy(visible = false))), role.scope()))
        assertThrows(IllegalArgumentException::class.java) { RoleMomentDraftRequest(source, response.copy(audience = emptySet())) }
        val like = response.copy(trigger = MomentTrigger.UserLike)
        assertTrue(RoleMomentDraftRequest(source, like).content.contains("点了赞"))
        assertNull(like.parentId)
        assertFalse(like.matches(thread.copy(moment = post.copy(liked = false)), role.scope()))
        assertThrows(IllegalArgumentException::class.java) { like.copy(moment = post.copy(liked = false)) }
    }

    @Test fun responseUsesCommentLimitAndNeedsACompleteModelRound() = runTest {
        val draft = RoleMomentDraftRequest(source, MomentResponse(post.owner(), post, thread.audience(), null, MomentTrigger.Post))
        val longBody = "星".repeat(RoleMomentText.COMMENT_LIMIT)
        fun service(vararg events: ChatStreamEvent) = object : AIService {
            override fun sendMessage(request: RequestSnapshot, key: String): Flow<String> = error("应使用事件流")
            override fun sendEvents(request: RequestSnapshot, key: String) = flowOf(*events)
        }
        val complete = service(ChatStreamEvent.Text(longBody), ChatStreamEvent.Text("光"), ChatStreamEvent.RoundEnd)
        assertEquals(longBody + "光", generateRoleMomentText(complete, RoleMomentDraftRequest(source, MomentTopic("星空")), ""))
        val invalid = listOf(
            complete to "MOMENT_DRAFT_FORMAT",
            service(ChatStreamEvent.Text("未完成")) to "TRUNCATED",
            service(ChatStreamEvent.Reasoning, ChatStreamEvent.RoundEnd) to "MOMENT_DRAFT_FORMAT",
            service(ChatStreamEvent.RoundEnd, ChatStreamEvent.Text("多余片段")) to "PROTOCOL"
        )
        for ((stream, code) in invalid) {
            try {
                generateRoleMomentText(stream, draft, "")
                fail("未拒绝无效回应")
            } catch (failure: ChatFailure) {
                assertEquals(code, failure.code)
            }
        }
    }
}
