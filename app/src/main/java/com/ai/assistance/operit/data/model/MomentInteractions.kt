package com.ai.assistance.operit.data.model

internal data class MomentCommentRow(
    val comment: RoleMomentComment,
    val parent: RoleMomentComment?,
    val depth: Int
)

/** 同层按时间排序，每条回复跟在所回复的评论下。迭代遍历避免长对话耗尽调用栈。 */
internal fun momentCommentRows(momentId: String, comments: List<RoleMomentComment>): List<MomentCommentRow> {
    require(comments.all { it.momentId == momentId })
    require(comments.map { it.id }.toSet().size == comments.size)
    val children = comments.sortedWith(compareBy<RoleMomentComment> { it.createdAt }.thenBy { it.id })
        .groupBy { it.parentCommentId }
    val pending = ArrayDeque<MomentCommentRow>()
    val rows = ArrayList<MomentCommentRow>(comments.size)
    children[null]?.asReversed()?.forEach { pending.addLast(MomentCommentRow(it, null, 0)) }
    while (pending.isNotEmpty()) {
        val row = pending.removeLast()
        rows.add(row)
        children[row.comment.id]?.asReversed()?.forEach {
            pending.addLast(MomentCommentRow(it, row.comment, row.depth + 1))
        }
    }
    // 每条评论至多一个父节点。无法从顶层走到的节点必有断链或环。
    require(rows.size == comments.size)
    return rows
}

/** 备份导入在写库前校验。已撤销可见性的参与者仍可拥有历史评论。 */
fun validateMomentInteractions(
    momentIds: Set<String>,
    roles: Set<RoleAccessScope>,
    participants: List<RoleMomentParticipant>,
    comments: List<RoleMomentComment>
) {
    val membership = HashSet<Pair<String, RoleAccessScope>>()
    participants.forEach {
        require(it.momentId in momentIds && it.scope() in roles)
        require(membership.add(it.momentId to it.scope()))
    }
    require(comments.map { it.id }.toSet().size == comments.size)
    comments.forEach { comment ->
        require(comment.momentId in momentIds && comment.createdAt >= 0)
        RoleMomentText.validate(comment.content, RoleMomentText.COMMENT_LIMIT)
        comment.authorScope()?.let { require((comment.momentId to it) in membership) }
    }
    comments.groupBy { it.momentId }.forEach { (momentId, group) -> momentCommentRows(momentId, group) }
}
