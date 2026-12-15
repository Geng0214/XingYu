package com.ai.assistance.operit.api.chat

import androidx.room.withTransaction
import com.ai.assistance.operit.data.db.AppDatabase
import com.ai.assistance.operit.data.model.*
import java.util.UUID

internal sealed interface RoleMomentChange {
    data class Post(
        val owner: RoleAccessScope,
        val audience: Set<RoleAccessScope>,
        val text: String,
        val draft: RoleMomentDraftRequest? = null
    ) : RoleMomentChange

    data class Visibility(
        val owner: RoleAccessScope,
        val momentId: String,
        val previous: Set<RoleAccessScope>,
        val audience: Set<RoleAccessScope>
    ) : RoleMomentChange

    data class RoleLike(
        val timeline: RoleAccessScope,
        val momentId: String,
        val actor: RoleAccessScope,
        val liked: Boolean
    ) : RoleMomentChange

    data class Comment(
        val timeline: RoleAccessScope,
        val momentId: String,
        val parentCommentId: String?,
        val text: String
    ) : RoleMomentChange

    // 回复的作者、动态和父评论由用户确认过的请求绑定，编辑草稿只能改正文。
    data class Respond(val draft: RoleMomentDraftRequest, val text: String) : RoleMomentChange
}

private fun changed(): Nothing = throw ChatFailure("MOMENT_CHANGED")

private suspend fun AppDatabase.momentRole(scope: RoleAccessScope): RoleEntity {
    val role = dao().role(scope.roleId)
    if (role == null || role.spaceId != scope.spaceId) changed()
    return role
}

private suspend fun AppDatabase.currentThread(scope: RoleAccessScope, id: String): RoleMomentThread =
    moments().thread(scope.roleId, scope.spaceId, id) ?: changed()

/** 放在生成前和确认发布时各自的数据库事务中，防止过期预览越过可见范围或回复已删除的评论。 */
internal suspend fun AppDatabase.requireCurrentMomentDraft(request: RoleMomentDraftRequest) {
    val source = request.source
    val role = dao().role(source.role.id)
    if (role == null || role != source.role || dao().config(source.config.id) != source.config ||
        (role.defaultConfigId != source.config.id && dao().privateChat(role.id, role.spaceId)?.configId != source.config.id)
    ) throw ChatFailure("MOMENT_SOURCE_CHANGED")

    val input = request.input
    if (input !is MomentResponse) return
    val thread = currentThread(input.timeline, input.moment.id)
    if (!input.matches(thread, role.scope())) changed()
    if (input.moment.author == MomentAuthor.ROLE && momentRole(input.moment.owner()).name != input.authorRoleName) changed()
    val trigger = input.trigger
    if (trigger is MomentTrigger.Comment) {
        trigger.parent.authorScope()?.let { if (momentRole(it).name != trigger.roleName) changed() }
    }
}

internal suspend fun AppDatabase.applyMomentChange(change: RoleMomentChange, privacyEpoch: Long): Unit = withTransaction {
    suspend fun checkDraft(request: RoleMomentDraftRequest) {
        if (request.source.privacyEpoch != privacyEpoch) throw ChatFailure("LOCKED")
        requireCurrentMomentDraft(request)
    }

    when (change) {
        is RoleMomentChange.Post -> {
            val owner = change.owner
            val author = if (change.draft == null) {
                momentRole(owner)
                MomentAuthor.USER
            } else {
                require(change.draft.input is MomentTopic && change.draft.source.role.scope() == owner)
                checkDraft(change.draft)
                MomentAuthor.ROLE
            }
            val content = change.text.trim()
            RoleMomentText.validate(content, RoleMomentText.POST_LIMIT)
            val post = RoleMoment(
                UUID.randomUUID().toString(), owner.roleId, owner.spaceId, author, content, false, System.currentTimeMillis()
            )
            moments().insert(post)
            addAudience(post.id, change.audience)
        }
        is RoleMomentChange.Visibility -> {
            val owner = change.owner
            val thread = currentThread(owner, change.momentId)
            if (thread.moment.owner() != owner || thread.audience() != change.previous) changed()
            val existing = thread.participants.associateBy { it.scope() }
            for ((scope, participant) in existing) {
                val visible = scope in change.audience
                if (participant.visible != visible && moments().setVisible(
                        owner.roleId, owner.spaceId, change.momentId, scope.roleId, scope.spaceId, visible
                    ) != 1
                ) changed()
            }
            addAudience(change.momentId, change.audience - existing.keys)
        }
        is RoleMomentChange.RoleLike -> {
            val rows = moments().setRoleLiked(
                change.timeline.roleId, change.timeline.spaceId, change.momentId,
                change.actor.roleId, change.actor.spaceId, change.liked
            )
            if (rows != 1) changed()
        }
        is RoleMomentChange.Comment -> {
            val thread = currentThread(change.timeline, change.momentId)
            if (change.parentCommentId != null && thread.comments.none { it.id == change.parentCommentId }) changed()
            addComment(change.momentId, change.parentCommentId, change.text, null)
        }
        is RoleMomentChange.Respond -> {
            val input = change.draft.input
            require(input is MomentResponse)
            checkDraft(change.draft)
            addComment(input.moment.id, input.parentId, change.text, change.draft.source.role.scope())
        }
    }
}

private suspend fun AppDatabase.addAudience(momentId: String, roles: Set<RoleAccessScope>) {
    if (roles.isEmpty()) return
    moments().insertParticipants(roles.map { scope ->
        momentRole(scope)
        RoleMomentParticipant(momentId, scope.roleId, scope.spaceId, visible = true, liked = false)
    })
}

private suspend fun AppDatabase.addComment(
    momentId: String, parentId: String?, text: String, author: RoleAccessScope?
) {
    val content = text.trim()
    RoleMomentText.validate(content, RoleMomentText.COMMENT_LIMIT)
    moments().insertComment(
        RoleMomentComment(
            UUID.randomUUID().toString(), momentId, content, System.currentTimeMillis(),
            author?.roleId, author?.spaceId, parentId
        )
    )
}
