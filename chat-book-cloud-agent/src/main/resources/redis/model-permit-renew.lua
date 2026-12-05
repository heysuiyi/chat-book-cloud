local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local renewed = {}
for i = 1, #KEYS do
    local token = ARGV[i + 1]
    local expires = redis.call('ZSCORE', KEYS[i], token)
    if expires and tonumber(expires) > now then
        redis.call('ZADD', KEYS[i], 'XX', now + tonumber(ARGV[1]), token)
        renewed[i] = 1
    else
        renewed[i] = 0
    end
end
return renewed
