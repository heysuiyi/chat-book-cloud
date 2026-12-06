-- Coverage of currently public articles first published in the last seven days, measured on home recommendations.
WITH report_clock AS (
    SELECT CURRENT_TIMESTAMP(3) AS observed_at
),
article_exposure AS (
    SELECT article.id,
           article.discovery_published_at AS published_at,
           clock.observed_at,
           COUNT(item.article_id) AS returned_items,
           MIN(CASE WHEN item.impression_at BETWEEN item.returned_at AND clock.observed_at
                    THEN item.impression_at END) AS first_impression_at
    FROM report_clock clock
    JOIN article ON article.discovery_published_at BETWEEN clock.observed_at - INTERVAL 7 DAY AND clock.observed_at
                AND article.status = 2 AND article.moderation_id IS NULL
    LEFT JOIN article_home_recommendation_item item
           ON item.article_id = article.id AND item.surface = 'HOME'
          AND item.returned_at BETWEEN article.discovery_published_at AND clock.observed_at
    GROUP BY article.id, article.discovery_published_at, clock.observed_at
),
article_counts AS (
    SELECT COUNT(*) AS recent_public_articles,
           COUNT(CASE WHEN returned_items = 0 THEN 1 END) AS not_returned_articles,
           COUNT(CASE WHEN returned_items > 0 AND first_impression_at IS NULL THEN 1 END)
               AS returned_without_impression_articles,
           COUNT(first_impression_at) AS exposed_articles,
           ROUND(AVG(TIMESTAMPDIFF(MICROSECOND, published_at, first_impression_at) / 60000000.0), 2)
               AS avg_minutes_to_first_impression,
           COUNT(CASE WHEN published_at + INTERVAL 24 HOUR <= observed_at THEN 1 END)
               AS articles_with_24h_observation,
           COUNT(CASE WHEN published_at + INTERVAL 24 HOUR <= observed_at
                           AND first_impression_at <= published_at + INTERVAL 24 HOUR THEN 1 END)
               AS exposed_within_24h_articles
    FROM article_exposure
)
SELECT recent_public_articles,
       not_returned_articles,
       returned_without_impression_articles,
       exposed_articles,
       ROUND(100.0 * (recent_public_articles - exposed_articles) / NULLIF(recent_public_articles, 0), 2)
           AS zero_impression_pct,
       avg_minutes_to_first_impression,
       articles_with_24h_observation,
       exposed_within_24h_articles,
       ROUND(100.0 * (articles_with_24h_observation - exposed_within_24h_articles)
             / NULLIF(articles_with_24h_observation, 0), 2) AS zero_impression_within_24h_pct
FROM article_counts;
