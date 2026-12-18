-- 限流 key（某个用户/IP + 某个接口）
-- KEYS[1] = 限流 key
-- ARGV[1] = 当前时间戳（毫秒）
-- ARGV[2] = 窗口大小（毫秒）
-- ARGV[3] = 窗口内允许的最大请求数
-- ARGV[4] = 本次请求的唯一标识

local key = KEYS[1]
local now = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local limit = tonumber(ARGV[3])
local member = ARGV[4]

-- 1. 删掉窗口外的旧记录（score 在 0 ~ now-window 之间的）
redis.call('ZREMRANGEBYSCORE', key, 0, now - window)

-- 2. 数一数窗口内还有几次请求
local current = redis.call('ZCARD', key)

-- 3. 已经达到上限 → 拒绝
if current >= limit then
    return 0
end

-- 4. 没到上限 → 记下这次请求，并设置过期时间兜底
redis.call('ZADD', key, now, member)
redis.call('PEXPIRE', key, window)

return 1
