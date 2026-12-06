local values = {redis.call('GET', KEYS[1]) or ''}
for index = 2, #KEYS do
  values[#values + 1] = redis.call('HGETALL', KEYS[index])
end
return values
