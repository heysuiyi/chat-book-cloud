local values = {redis.call('GET', KEYS[1]) or ''}
for index = 2, #KEYS do
  local day = redis.call('HMGET', KEYS[index], 'calls', 'reported', 'input', 'output')
  for _, value in ipairs(day) do
    values[#values + 1] = value or '0'
  end
end
return values
