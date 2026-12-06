-- Read-only coverage for all public articles, the latest 150 baseline candidates, and each category.
WITH public_articles AS (
    SELECT id, category, discovery_published_at
    FROM article
    WHERE status = 2 AND moderation_id IS NULL
),
recent_baseline AS (
    SELECT id
    FROM public_articles
    ORDER BY discovery_published_at DESC, id DESC
    LIMIT 150
),
active_article_topics AS (
    SELECT relation.article_id, relation.system_tag_id
    FROM article_system_tag_rel relation
    JOIN public_articles article ON article.id = relation.article_id
    JOIN system_tag topic ON topic.id = relation.system_tag_id
    WHERE topic.status = 'ACTIVE' AND topic.dimension = 'topic'
),
topic_public_counts AS (
    SELECT system_tag_id, COUNT(*) AS public_articles_with_topic
    FROM active_article_topics
    GROUP BY system_tag_id
),
article_topic_status AS (
    SELECT article_topic.article_id,
           MAX(topic_counts.public_articles_with_topic > 1) AS has_public_topic_peer
    FROM active_article_topics article_topic
    JOIN topic_public_counts topic_counts ON topic_counts.system_tag_id = article_topic.system_tag_id
    GROUP BY article_topic.article_id
),
report_scopes AS (
    SELECT 1 AS scope_order, 'ALL_PUBLIC' AS scope_name, CAST(NULL AS SIGNED) AS category
    UNION ALL SELECT 2, 'RECENT_BASELINE', NULL
    UNION ALL SELECT DISTINCT 3, 'CATEGORY', category FROM public_articles
),
articles_by_scope AS (
    SELECT 'ALL_PUBLIC' AS scope_name, CAST(NULL AS SIGNED) AS category, id FROM public_articles
    UNION ALL SELECT 'RECENT_BASELINE', NULL, id FROM recent_baseline
    UNION ALL SELECT 'CATEGORY', category, id FROM public_articles
)
SELECT scope.scope_name,
       scope.category,
       COUNT(item.id) AS public_articles,
       COUNT(topic_status.article_id) AS articles_with_active_topic,
       COUNT(CASE WHEN topic_status.has_public_topic_peer = 1 THEN 1 END) AS articles_with_public_topic_peer,
       COUNT(item.id) - COUNT(topic_status.article_id) AS articles_without_active_topic,
       ROUND(100.0 * COUNT(topic_status.article_id) / NULLIF(COUNT(item.id), 0), 2) AS topic_coverage_pct,
       ROUND(100.0 * COUNT(CASE WHEN topic_status.has_public_topic_peer = 1 THEN 1 END)
             / NULLIF(COUNT(item.id), 0), 2) AS peer_coverage_pct
FROM report_scopes scope
LEFT JOIN articles_by_scope item ON item.scope_name = scope.scope_name AND item.category <=> scope.category
LEFT JOIN article_topic_status topic_status ON topic_status.article_id = item.id
GROUP BY scope.scope_order, scope.scope_name, scope.category
ORDER BY scope.scope_order, scope.category;
