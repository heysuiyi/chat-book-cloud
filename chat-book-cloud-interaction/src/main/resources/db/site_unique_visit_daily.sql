CREATE TABLE IF NOT EXISTS site_unique_visit_daily
(
    visit_date   DATE       NOT NULL,
    visitor_hash BINARY(32) NOT NULL,
    PRIMARY KEY (visit_date, visitor_hash)
) COMMENT 'Daily anonymous site visitors';
