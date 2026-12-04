package com.putl.agentservice.book;

import java.util.List;

/** 作者提供的整书写作计划，章节按目录顺序排列。 */
public record BookWritingPlan(String bookId, String title, String goal, String audience, List<String> materials,
                              List<String> styleRules, List<Chapter> chapters) {

    public record Chapter(String chapterId, String title, String goal, List<String> outline, List<String> materials,
                          List<String> prerequisites, List<PrerequisiteVersion> prerequisiteVersions) {
        public Chapter(String chapterId, String title, String goal, List<String> outline, List<String> materials,
                       List<String> prerequisites) {
            this(chapterId, title, goal, outline, materials, prerequisites, null);
        }
    }

    public record PrerequisiteVersion(String chapterId, Integer draftId, Integer versionNo) {
    }
}
