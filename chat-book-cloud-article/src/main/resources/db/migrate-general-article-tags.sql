-- Seed a general-purpose tag vocabulary. Existing tags and their relations are preserved.
insert into system_tag (name, code, dimension, description, sort, recommend_weight) values
('文化与艺术', 'TOPIC_CULTURE_ARTS', 'topic', '文学、美术、音乐、影视与文化评论', 100, 1.00),
('历史与社会', 'TOPIC_HISTORY_SOCIETY', 'topic', '历史、社会议题与公共生活', 110, 1.00),
('科学与自然', 'TOPIC_SCIENCE_NATURE', 'topic', '科学发现、自然世界与环境', 120, 1.00),
('教育与成长', 'TOPIC_EDUCATION_GROWTH', 'topic', '教育、学习与个人成长', 130, 1.00),
('生活方式', 'TOPIC_LIFESTYLE', 'topic', '日常生活、饮食、家居与兴趣', 140, 1.00),
('旅行与地方', 'TOPIC_TRAVEL_PLACES', 'topic', '旅行体验、地方文化与城市观察', 150, 1.00),
('商业与经济', 'TOPIC_BUSINESS_ECONOMY', 'topic', '商业、市场与经济观察', 160, 1.00),
('科技与数字生活', 'TOPIC_DIGITAL_LIFE', 'topic', '科技、计算与数字时代的生活', 170, 1.00),
('随笔', 'FORMAT_ESSAY', 'format', '个人见闻、经验或思考', 200, 1.00),
('评论', 'FORMAT_COMMENTARY', 'format', '围绕作品、事件或议题表达观点', 210, 1.00),
('访谈', 'FORMAT_INTERVIEW', 'format', '以访谈或对话为主体', 220, 1.00),
('指南', 'FORMAT_GUIDE', 'format', '提供步骤、方法或实用建议', 230, 1.00),
('日常生活', 'SCENE_EVERYDAY', 'scene', '用于日常生活的内容', 300, 1.00),
('工作与学习', 'SCENE_WORK_STUDY', 'scene', '用于工作或学习的内容', 310, 1.00),
('大众读者', 'AUDIENCE_GENERAL', 'audience', '适合不同背景的读者', 400, 1.00),
('专业读者', 'AUDIENCE_SPECIALIST', 'audience', '适合具有相关背景知识的读者', 410, 1.00)
ON DUPLICATE KEY UPDATE code = system_tag.code;
