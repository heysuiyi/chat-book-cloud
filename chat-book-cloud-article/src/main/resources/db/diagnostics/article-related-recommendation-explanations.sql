-- Compare recent detail-page recommendations by explanation stored at response time.
SELECT explanation,
       COUNT(*) AS returned_items,
       COUNT(impression_at) AS visible_items,
       COUNT(clicked_at) AS clicked_items,
       COUNT(CASE WHEN impression_at IS NOT NULL AND clicked_at IS NOT NULL THEN 1 END) AS visible_and_clicked,
       ROUND(100.0 * COUNT(CASE WHEN impression_at IS NOT NULL AND clicked_at IS NOT NULL THEN 1 END)
             / NULLIF(COUNT(impression_at), 0), 2) AS visible_click_pct
FROM article_home_recommendation_item
WHERE surface = 'RELATED_ARTICLE'
  AND returned_at >= CURRENT_TIMESTAMP - INTERVAL 7 DAY
GROUP BY explanation
ORDER BY FIELD(explanation, 'NONE', 'TOPIC', 'TOPIC_AND_TASK');
