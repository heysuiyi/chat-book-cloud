local token = ARGV[1]
local lease = tonumber(ARGV[2])
if ARGV[3] == '1' and redis.call('EXISTS', KEYS[2]) == 1 then
    return -2
end
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local selected = 0
local best_remaining = 0

for i = 3, #KEYS do
    local configured = redis.call('HGET', KEYS[1], KEYS[i])
    if configured and tonumber(configured) ~= tonumber(ARGV[i + 1]) then
        return -1
    end
end

for i = 3, #KEYS do
    local limit = tonumber(ARGV[i + 1])
    redis.call('HSETNX', KEYS[1], KEYS[i], limit)
    redis.call('ZREMRANGEBYSCORE', KEYS[i], '-inf', now)
    local remaining = limit - redis.call('ZCARD', KEYS[i])
    if remaining > best_remaining then
        selected = i
        best_remaining = remaining
    end
end

if selected == 0 then
    return 0
end
redis.call('ZADD', KEYS[selected], now + lease, token)
return selected - 2
