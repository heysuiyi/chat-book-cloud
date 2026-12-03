CREATE TABLE IF NOT EXISTS site_page_view_daily
(
    view_date  DATE        NOT NULL,
    page_key   VARCHAR(32) NOT NULL,
    view_count BIGINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (view_date, page_key)
) COMMENT 'Daily site page views by route';
