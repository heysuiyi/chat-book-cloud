CREATE TABLE IF NOT EXISTS article_home_recommendation_item
(
    recommendation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    article_id        INT NOT NULL,
    page_no           INT NOT NULL,
    page_position     INT NOT NULL,
    returned_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    impression_at     DATETIME(3) NULL,
    clicked_at        DATETIME(3) NULL,
    PRIMARY KEY (recommendation_id, article_id),
    KEY idx_home_recommendation_returned (returned_at),
    KEY idx_home_recommendation_article_returned (article_id, returned_at)
)
    COMMENT '首页推荐返回、可见曝光和点击归因';
