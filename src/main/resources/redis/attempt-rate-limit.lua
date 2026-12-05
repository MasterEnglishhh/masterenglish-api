local key = KEYS[1]
local now = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local limit = tonumber(ARGV[3])
local member = ARGV[4]
local cutoff = now - window

redis.call('ZREMRANGEBYSCORE', key, '-inf', cutoff)
local count = redis.call('ZCARD', key)
if count >= limit then
    local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
    local waitMs = window
    if oldest[2] ~= nil then
        waitMs = math.max(1, (tonumber(oldest[2]) + window) - now)
    end
    return waitMs
end

redis.call('ZADD', key, now, member)
redis.call('PEXPIRE', key, window)
return 0
