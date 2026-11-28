package com.personaos.research;

import java.time.LocalDateTime;

/**
 * 一条只读外部研究信息。
 *
 * <p>这个记录只保存适合展示的轻量元数据：来源名、标题、URL、可选摘要和可选发布时间。
 * 它不保存原始 HTML 或大段正文，因此第一版外部研究可以把上下文追加到每日复盘里，
 * 同时不引入新的持久化模型。</p>
 *
 * @param sourceName 人类可读的来源名称
 * @param title 条目标题
 * @param url 条目的规范 URL；来源没有提供时可为空
 * @param summary 来源提供的短摘要或描述
 * @param publishedAt 来源提供且能解析的发布时间
 */
public record ResearchItem(
        String sourceName,
        String title,
        String url,
        String summary,
        LocalDateTime publishedAt
) {
}
