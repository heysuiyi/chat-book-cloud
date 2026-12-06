local since = redis.call('GET', KEYS[1])
if not since or ARGV[1] < since then
  redis.call('SET', KEYS[1], ARGV[1])
end

local calls = redis.call('HINCRBY', KEYS[2], 'calls', 1)
redis.call('HINCRBY', KEYS[2], 'reported', ARGV[4])
redis.call('HINCRBY', KEYS[2], 'input', ARGV[2])
redis.call('HINCRBY', KEYS[2], 'output', ARGV[3])
if calls == 1 then
  redis.call('EXPIRE', KEYS[2], 2764800)
end
return calls
