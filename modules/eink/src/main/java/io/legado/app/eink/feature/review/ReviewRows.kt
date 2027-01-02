package io.legado.app.eink.feature.review

import io.legado.app.eink.contract.ReviewCommentUiModel
import io.legado.app.eink.contract.ReviewReplyUiModel

internal sealed class ReviewRow(val key: String) {
    data class Comment(val value: ReviewCommentUiModel, val state: ReviewReplyState?) :
        ReviewRow("comment:" + value.id)
    data class Reply(val parentId: String, val value: ReviewReplyUiModel) :
        ReviewRow("reply:" + parentId.length + ":" + parentId + value.id)
    data class Actions(val parent: ReviewCommentUiModel, val state: ReviewReplyState) :
        ReviewRow("actions:" + parent.id)
}

/** A reply thread can span several screens. Give each reply its own measured lazy row. */
internal fun reviewRows(
    comments: List<ReviewCommentUiModel>,
    states: Map<String, ReviewReplyState>,
): List<ReviewRow> = buildList {
    for (comment in comments) {
        val state = states[comment.id]
        add(ReviewRow.Comment(comment, state))
        if (state?.expanded != true) continue
        for (reply in state.replies) add(ReviewRow.Reply(comment.id, reply))
        if (state.hasMore || state.error != null || state.replies.isEmpty()) {
            add(ReviewRow.Actions(comment, state))
        }
    }
}

internal fun reviewPageStarts(
    lineCount: Int,
    height: Float,
    start: (Int) -> Int,
    top: (Int) -> Float,
    bottom: (Int) -> Float,
): List<Int> = buildList {
    add(0)
    var first = 0
    for (line in 1 until lineCount) {
        if (bottom(line) - top(first) > height) {
            if (start(line) > last()) add(start(line))
            first = line
        }
    }
}
