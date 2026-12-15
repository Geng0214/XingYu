package com.ai.assistance.operit.data.model

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class MomentAuthor { USER, ROLE }

@Entity(
    tableName = "role_moments",
    foreignKeys = [ForeignKey(
        entity = RoleEntity::class,
        parentColumns = ["id", "spaceId"],
        childColumns = ["roleId", "spaceId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["roleId", "spaceId", "createdAt", "id"])]
)
data class RoleMoment(
    @PrimaryKey val id: String,
    val roleId: String,
    val spaceId: String,
    val author: MomentAuthor,
    val content: String,
    val liked: Boolean,
    val createdAt: Long
) {
    fun owner() = RoleAccessScope(roleId, spaceId)
}

// 可见范围是发布时明确选中的角色集合。撤销可见性只停止后续参与，保留已发布的互动。
@Entity(
    tableName = "role_moment_participants",
    primaryKeys = ["momentId", "roleId", "spaceId"],
    foreignKeys = [
        ForeignKey(
            entity = RoleMoment::class, parentColumns = ["id"], childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = RoleEntity::class, parentColumns = ["id", "spaceId"], childColumns = ["roleId", "spaceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["roleId", "spaceId", "visible", "momentId"])]
)
data class RoleMomentParticipant(
    val momentId: String,
    val roleId: String,
    val spaceId: String,
    val visible: Boolean,
    val liked: Boolean
) {
    fun scope() = RoleAccessScope(roleId, spaceId)
}

@Entity(
    tableName = "role_moment_comments",
    foreignKeys = [
        ForeignKey(
            entity = RoleMoment::class, parentColumns = ["id"], childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = RoleMomentParticipant::class, parentColumns = ["momentId", "roleId", "spaceId"],
            childColumns = ["momentId", "roleId", "spaceId"], onDelete = ForeignKey.CASCADE
        ),
        // 恢复备份时子评论可能先于父评论插入，提交事务时再校验同帖引用。
        ForeignKey(
            entity = RoleMomentComment::class, parentColumns = ["momentId", "id"],
            childColumns = ["momentId", "parentCommentId"], onDelete = ForeignKey.CASCADE, deferred = true
        )
    ],
    indices = [
        Index(value = ["momentId", "id"], unique = true),
        Index(value = ["momentId", "parentCommentId"]),
        Index(value = ["momentId", "roleId", "spaceId"])
    ]
)
data class RoleMomentComment(
    @PrimaryKey val id: String,
    val momentId: String,
    val content: String,
    val createdAt: Long,
    val roleId: String? = null,
    val spaceId: String? = null,
    val parentCommentId: String? = null
) {
    init {
        require((roleId == null) == (spaceId == null))
        require(id != parentCommentId)
    }

    fun authorScope(): RoleAccessScope? = roleId?.let { RoleAccessScope(it, requireNotNull(spaceId)) }
}

data class RoleMomentThread(
    @Embedded val moment: RoleMoment,
    @Relation(parentColumn = "id", entityColumn = "momentId")
    val comments: List<RoleMomentComment>,
    @Relation(parentColumn = "id", entityColumn = "momentId")
    val participants: List<RoleMomentParticipant> = emptyList()
) {
    fun audience(): Set<RoleAccessScope> = participants.filter { it.visible }.mapTo(linkedSetOf()) { it.scope() }

    fun canParticipate(scope: RoleAccessScope) =
        participants.any { it.momentId == moment.id && it.visible && it.scope() == scope }
}

object RoleMomentText {
    const val POST_LIMIT = 4000
    const val COMMENT_LIMIT = 1000
    const val TOPIC_LIMIT = 500

    fun validate(text: String, limit: Int) {
        require(text.isNotBlank() && text.length <= limit)
        require(text.none { it.isISOControl() && it != '\n' && it != '\t' })
        require(Charsets.UTF_8.newEncoder().canEncode(text))
    }
}
