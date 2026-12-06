-- Read-only review sample of recent public articles without an active catalog topic.
SELECT article.id,
       article.title,
       article.category,
       article.create_time,
       CASE
           WHEN EXISTS (
               SELECT 1
               FROM article_system_tag_rel relation
               JOIN system_tag topic ON topic.id = relation.system_tag_id
               WHERE relation.article_id = article.id AND topic.dimension = 'topic' AND topic.status = 'DISABLED'
           ) THEN 'DISABLED_TOPIC'
           WHEN EXISTS (
               SELECT 1
               FROM article_system_tag_rel relation
               JOIN system_tag tag ON tag.id = relation.system_tag_id
               WHERE relation.article_id = article.id AND tag.status = 'ACTIVE'
           ) THEN 'OTHER_SYSTEM_TAGS'
           WHEN EXISTS (
               SELECT 1
               FROM article_author_tag_rel relation
               JOIN author_tag tag ON tag.id = relation.author_tag_id
               WHERE relation.article_id = article.id AND tag.status = 'ACTIVE'
           ) THEN 'AUTHOR_TAGS'
           ELSE 'NO_ACTIVE_TAGS'
       END AS gap_reason
FROM article
WHERE article.status = 2 AND article.moderation_id IS NULL
AND NOT EXISTS (
    SELECT 1
    FROM article_system_tag_rel relation
    JOIN system_tag topic ON topic.id = relation.system_tag_id
    WHERE relation.article_id = article.id AND topic.dimension = 'topic' AND topic.status = 'ACTIVE'
)
ORDER BY article.create_time DESC, article.id DESC
LIMIT 50;
