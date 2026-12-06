-- Add the reader-facing catalog dimension without updating existing labels or relations.
INSERT INTO system_tag (name, code, dimension, description, sort, recommend_weight) VALUES
('动手学习', 'READER_TASK_LEARN', 'reader_task', '在引导下完成练习，获得可验证的学习结果', 500, 1.00),
('完成操作', 'READER_TASK_DO', 'reader_task', '按步骤完成明确的操作目标，含前置条件与结果验证', 510, 1.00),
('排查故障', 'READER_TASK_TROUBLESHOOT', 'reader_task', '从异常现象出发，定位原因、处理并验证恢复', 520, 1.00),
('查阅参考', 'READER_TASK_REFERENCE', 'reader_task', '快速查找命令、参数、规则、适用范围或返回值', 530, 1.00),
('理解原理', 'READER_TASK_UNDERSTAND', 'reader_task', '理解概念、因果机制、设计依据或取舍', 540, 1.00)
ON DUPLICATE KEY UPDATE code = system_tag.code;
