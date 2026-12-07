package io.rcagent.knowledge;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class MarkdownChunkerTest {
    @Test void splitsLongChineseSectionsWithHeadingBreadcrumbsAndBoundedOverlap() {
        String paragraph = "连接池等待时间持续升高时，先核对最大连接数与慢 SQL，再观察回收线程。";
        String content = "# 订单服务手册\n\n## 排查步骤\n\n"
                + (paragraph.repeat(40)) + "\n\n## 回滚预案\n\n" + (paragraph.repeat(40));
        var chunks = MarkdownChunker.chunk("订单服务手册", content);

        assertThat(chunks.size()).isGreaterThan(2);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.charCount()).isEqualTo(chunk.content().length());
            assertThat(chunk.content().length()).isLessThanOrEqualTo(MarkdownChunker.MAX_CHARS);
            assertThat(chunk.headingPath()).startsWith("订单服务手册");
        });
        assertThat(chunks).anySatisfy(chunk -> assertThat(chunk.headingPath()).contains("排查步骤"));
        assertThat(chunks).anySatisfy(chunk -> assertThat(chunk.headingPath()).contains("回滚预案"));

        // Consecutive chunks in the same heading overlap by 80-120 characters.
        var sameSection = chunks.stream()
                .filter(chunk -> chunk.headingPath().contains("排查步骤")).toList();
        assertThat(sameSection.size()).isGreaterThan(1);
        for (int index = 1; index < sameSection.size(); index++) {
            String previous = sameSection.get(index - 1).content();
            String current = sameSection.get(index).content();
            String tail = previous.substring(Math.max(0, previous.length() - 120));
            boolean overlap = false;
            for (int length = 80; length <= 120 && length <= tail.length(); length++) {
                if (current.startsWith(tail.substring(tail.length() - length))) overlap = true;
            }
            assertThat(overlap)
                    .as("chunk %s overlaps its predecessor by 80-120 chars", index)
                    .isTrue();
        }
    }

    @Test void headingLikeTextInsideFencesStaysContent() {
        String content = "# 手册\n\n```bash\n# 这不是标题\nkubectl get pods\n```\n\n正文";
        var chunks = MarkdownChunker.chunk("手册", content);
        assertThat(chunks).hasSize(1);
        assertThat(chunks.getFirst().headingPath()).isEqualTo("手册");
        assertThat(chunks.getFirst().content()).contains("# 这不是标题", "kubectl get pods");
    }

    @Test void plainChineseTextWithoutHeadingsUsesTheTitleAsItsBreadcrumb() {
        var chunks = MarkdownChunker.chunk("连接池手册", "连接池耗尽时检查等待时间。".repeat(30));
        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.headingPath()).isEqualTo("连接池手册"));
    }

    @Test void shortSectionRemainsOneChunkEvenBelowTheTargetSize() {
        var chunks = MarkdownChunker.chunk("手册", "# 手册\n\n短内容");
        assertThat(chunks).hasSize(1);
        assertThat(chunks.getFirst().content()).contains("短内容");
        assertThat(chunks.getFirst().charCount()).isLessThan(MarkdownChunker.MIN_CHARS);
    }

    @Test void deterministicChunkingRebuildsTheSameRowsInTheSameOrder() {
        String content = "# A\n\n" + "中文段落。".repeat(200) + "\n\n## B\n\n" + "另一个段落。".repeat(100);
        var first = MarkdownChunker.chunk("文档", content);
        var second = MarkdownChunker.chunk("文档", content);
        assertThat(first).isEqualTo(second);
        assertThat(first).extracting(MarkdownChunker.Chunk::headingPath)
                .containsSubsequence("文档 > A", "文档 > A > B");
        assertThat(first).allSatisfy(chunk -> assertThat(chunk.content()).isNotBlank());
    }
}
