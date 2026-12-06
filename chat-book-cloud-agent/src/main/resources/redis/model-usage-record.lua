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

local function recordRoute(sinceKey, bucket, period, ttl)
  local first = redis.call('GET', sinceKey)
  if not first or period < first then
    redis.call('SET', sinceKey, period)
  end

  local route = ARGV[5]
  redis.call('HINCRBY', bucket, route .. 'calls', 1)
  redis.call('HINCRBY', bucket, route .. 'reported', ARGV[4])
  redis.call('HINCRBY', bucket, route .. 'input', ARGV[2])
  redis.call('HINCRBY', bucket, route .. 'output', ARGV[3])
  if ARGV[6] ~= '' then
    redis.call('HINCRBY', bucket, route .. 'read', ARGV[6])
    redis.call('HINCRBY', bucket, route .. 'readReported', 1)
  end
  if ARGV[7] ~= '' then
    redis.call('HINCRBY', bucket, route .. 'write', ARGV[7])
    redis.call('HINCRBY', bucket, route .. 'writeReported', 1)
  end
  if ARGV[9] ~= '' then
    redis.call('HINCRBY', bucket, route .. 'hitInput', ARGV[9])
    redis.call('HINCRBY', bucket, route .. 'missInput', ARGV[10])
  end
  redis.call('EXPIRE', bucket, ttl)
end

recordRoute(KEYS[3], KEYS[4], ARGV[1], 2764800)
recordRoute(KEYS[5], KEYS[6], ARGV[8], 172800)
return calls
