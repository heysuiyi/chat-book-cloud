-- Compare recent home recommendation items by their source at the time the page was returned.
WITH source_counts AS (
    SELECT COALESCE(candidate_source, 'UNATTRIBUTED') AS source,
           COUNT(*) AS returned_items,
           COUNT(impression_at) AS visible_items,
           COUNT(clicked_at) AS clicked_items,
           COUNT(qualified_read_at) AS qualified_read_items,
           COUNT(CASE WHEN impression_at IS NOT NULL AND clicked_at IS NOT NULL THEN 1 END) AS visible_and_clicked,
           COUNT(CASE WHEN impression_at IS NOT NULL AND clicked_at IS NOT NULL
                           AND qualified_read_at IS NOT NULL THEN 1 END) AS visible_clicked_and_read
    FROM article_home_recommendation_item
    WHERE surface = 'HOME'
      AND returned_at >= CURRENT_TIMESTAMP - INTERVAL 7 DAY
    GROUP BY COALESCE(candidate_source, 'UNATTRIBUTED')
)
SELECT source, returned_items, visible_items, clicked_items, qualified_read_items, visible_and_clicked,
       visible_clicked_and_read,
       ROUND(100.0 * visible_and_clicked / NULLIF(visible_items, 0), 2) AS visible_click_pct,
       ROUND(100.0 * visible_clicked_and_read / NULLIF(visible_items, 0), 2) AS visible_to_read_pct
FROM source_counts
ORDER BY source;
