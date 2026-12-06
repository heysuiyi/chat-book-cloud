-- Recent public articles that did not receive a home recommendation impression in their first 24 hours.
WITH report_clock AS (
    SELECT CURRENT_TIMESTAMP(3) AS observed_at
),
public_baseline AS (
    -- Match the public candidate query before followed authors, interleaving and exploration slots.
    SELECT id
    FROM article
    WHERE status = 2 AND moderation_id IS NULL
    ORDER BY discovery_published_at DESC, id DESC
    LIMIT 150
),
eligible_articles AS (
    SELECT article.id, article.title, article.category, article.create_time, article.first_published_at,
           article.discovery_published_at AS published_at,
           article.discovery_published_at + INTERVAL 24 HOUR AS first_day_end_at
    FROM report_clock clock
    JOIN article ON article.discovery_published_at BETWEEN clock.observed_at - INTERVAL 7 DAY
                                            AND clock.observed_at - INTERVAL 24 HOUR
                AND article.status = 2 AND article.moderation_id IS NULL
),
first_day_returns AS (
    SELECT item.article_id, item.returned_at, item.page_no, item.page_position,
           COUNT(*) OVER (PARTITION BY item.article_id) AS returned_items,
           MAX(CASE WHEN item.impression_at BETWEEN item.returned_at AND article.first_day_end_at
                    THEN 1 ELSE 0 END) OVER (PARTITION BY item.article_id) AS had_impression,
           ROW_NUMBER() OVER (PARTITION BY item.article_id ORDER BY item.returned_at, item.recommendation_id)
               AS return_order
    FROM eligible_articles article
    JOIN article_home_recommendation_item item
      ON item.article_id = article.id AND item.surface = 'HOME'
     AND item.returned_at BETWEEN article.published_at AND article.first_day_end_at
)
SELECT article.id, article.title, article.category, article.create_time, article.first_published_at, article.published_at,
       baseline.id IS NOT NULL AS in_current_public_baseline,
       CASE WHEN first_return.article_id IS NULL THEN 'NOT_RETURNED' ELSE 'RETURNED_WITHOUT_IMPRESSION' END
           AS first_day_gap,
       COALESCE(first_return.returned_items, 0) AS first_day_returned_items,
       first_return.returned_at AS first_returned_at,
       first_return.page_no AS first_return_page,
       first_return.page_position AS first_return_position
FROM eligible_articles article
LEFT JOIN first_day_returns first_return ON first_return.article_id = article.id AND first_return.return_order = 1
LEFT JOIN public_baseline baseline ON baseline.id = article.id
WHERE COALESCE(first_return.had_impression, 0) = 0
ORDER BY article.published_at DESC, article.id DESC
LIMIT 50;
