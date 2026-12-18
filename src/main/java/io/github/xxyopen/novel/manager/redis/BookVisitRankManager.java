package io.github.xxyopen.novel.manager.redis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.xxyopen.novel.core.constant.CacheConsts;
import io.github.xxyopen.novel.dao.entity.BookInfo;
import io.github.xxyopen.novel.dao.mapper.BookInfoMapper;
import io.github.xxyopen.novel.dto.resp.BookRankRespDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.time.Duration;
import java.util.*;

/**
 * 点击量计数与点击榜管理
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BookVisitRankManager {

    private final StringRedisTemplate stringRedisTemplate;

    private final BookInfoMapper bookInfoMapper;

    private final ObjectMapper objectMapper;


    /**
     * 点击一次：总点击量 +1，并把这本书标记为“待同步”
     */
    public void incrementVisit(Long bookId) {
        if (bookId == null) {
            return;
        }
        String member = String.valueOf(bookId);
        ZSetOperations<String, String> zSetOps = stringRedisTemplate.opsForZSet();

        // 1. ZSet 里还没有这本书（新书 / Redis 数据丢过）：先从数据库补齐历史点击量
        Double score = zSetOps.score(CacheConsts.REDIS_VISIT_RANK_KEY, member);
        if (score == null) {
            BookInfo bookInfo = bookInfoMapper.selectById(bookId);
            if (bookInfo == null) {
                // 不存在的书，不记录，防止脏 id 污染榜单
                return;
            }
            double initScore = bookInfo.getVisitCount() == null ? 0D : bookInfo.getVisitCount();
            zSetOps.addIfAbsent(CacheConsts.REDIS_VISIT_RANK_KEY, member, initScore);
        }

        // 2. 总点击量 +1
        zSetOps.incrementScore(CacheConsts.REDIS_VISIT_RANK_KEY, member, 1D);

        // 3. 标记这本书本轮被点过，等定时任务同步
        stringRedisTemplate.opsForSet().add(CacheConsts.REDIS_VISIT_DIRTY_KEY, member);
    }

    /**
     * 首次启动（或 Redis 数据丢失后）把数据库里所有书的历史点击量灌进 ZSet
     */
    public void initRankIfAbsent() {
        Long size = stringRedisTemplate.opsForZSet().zCard(CacheConsts.REDIS_VISIT_RANK_KEY);
        if (size != null && size > 0) {
            return;
        }
        // 只查 id 和 visit_count 两列，不用查整行
        List<BookInfo> books = bookInfoMapper.selectList(
                new QueryWrapper<BookInfo>().select("id", "visit_count"));
        if (CollectionUtils.isEmpty(books)) {
            return;
        }
        for (BookInfo book : books) {
            double score = book.getVisitCount() == null ? 0D : book.getVisitCount();
            stringRedisTemplate.opsForZSet()
                    .add(CacheConsts.REDIS_VISIT_RANK_KEY, String.valueOf(book.getId()), score);
        }
        log.info("点击榜 ZSet 初始化完成，共 {} 本书", books.size());
    }

    /**
     * 定时任务入口：把这一轮被点过的书同步回数据库
     */
    public void snapshotRank() {
        // 1. 如果上次任务中断，残留的 processing 先处理掉，避免下面 RENAME 把它覆盖
        syncProcessing();

        // 2. 本轮 dirty 原子改名为 processing；处理期间的新点击会写进新的 dirty
        if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(CacheConsts.REDIS_VISIT_DIRTY_KEY))) {
            stringRedisTemplate.rename(CacheConsts.REDIS_VISIT_DIRTY_KEY,
                    CacheConsts.REDIS_VISIT_DIRTY_PROCESSING_KEY);
        }

        // 3. 同步到数据库
        syncProcessing();

        // 4. 刷新榜单快照
        refreshSnapshot();

    }

    /**
     * 把 processing 里的书 id 同步回数据库：用 ZSet 里的总分覆盖 visit_count
     */
    private void syncProcessing() {
        Set<String> members = stringRedisTemplate.opsForSet()
                .members(CacheConsts.REDIS_VISIT_DIRTY_PROCESSING_KEY);
        if (CollectionUtils.isEmpty(members)) {
            return;
        }
        for (String member : members) {
            // 取这本书在 ZSet 里的总点击量
            Double score = stringRedisTemplate.opsForZSet()
                    .score(CacheConsts.REDIS_VISIT_RANK_KEY, member);
            if (score == null) {
                continue;
            }
            // 覆盖写回数据库（幂等：写多少次结果都一样）
            bookInfoMapper.updateVisitCount(Long.valueOf(member), Math.round(score));
        }
        // 本轮处理完，删掉 processing
        stringRedisTemplate.delete(CacheConsts.REDIS_VISIT_DIRTY_PROCESSING_KEY);
    }


    /**
     * 取 ZSet 前 30 名（过滤掉字数为 0 的书），生成榜单 JSON 快照
     */
    private void refreshSnapshot() {
        // 多取一些候选，过滤后还能凑够 30 本
        Set<String> candidateIds = stringRedisTemplate.opsForZSet()
                .reverseRange(CacheConsts.REDIS_VISIT_RANK_KEY, 0, 59);
        if (CollectionUtils.isEmpty(candidateIds)) {
            return;
        }
        List<Long> ids = candidateIds.stream().map(Long::valueOf).toList();
        List<BookInfo> books = bookInfoMapper.selectBatchIds(ids);
        Map<Long, BookInfo> bookMap = new HashMap<>(books.size());
        for (BookInfo book : books) {
            bookMap.put(book.getId(), book);
        }

        List<BookRankRespDto> rankList = new ArrayList<>(30);
        // selectBatchIds 返回顺序不是排名顺序，必须按 candidateIds 的顺序组装
        for (Long id : ids) {
            BookInfo book = bookMap.get(id);
            if (book == null || book.getWordCount() == null || book.getWordCount() <= 0) {
                continue;
            }
            rankList.add(toRankDto(book));
            if (rankList.size() >= 30) {
                break;
            }
        }

        try {
            String json = objectMapper.writeValueAsString(rankList);
            stringRedisTemplate.opsForValue().set(
                    CacheConsts.REDIS_VISIT_RANK_SNAPSHOT_KEY, json, Duration.ofMinutes(10));
        } catch (Exception e) {
            log.error("刷新点击榜快照失败", e);
        }
    }

    /**
     * 读取榜单快照，没有则返回 null（由调用方兜底查库）
     */
    public List<BookRankRespDto> getRankSnapshot() {
        String json = stringRedisTemplate.opsForValue()
                .get(CacheConsts.REDIS_VISIT_RANK_SNAPSHOT_KEY);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<BookRankRespDto>>() {});
        } catch (Exception e) {
            log.error("读取点击榜快照失败", e);
            return null;
        }
    }

    /**
     * BookInfo -> BookRankRespDto，字段跟原来 BookRankCacheManager 拼的一致
     */
    private BookRankRespDto toRankDto(BookInfo v) {
        BookRankRespDto respDto = new BookRankRespDto();
        respDto.setId(v.getId());
        respDto.setCategoryId(v.getCategoryId());
        respDto.setCategoryName(v.getCategoryName());
        respDto.setBookName(v.getBookName());
        respDto.setAuthorName(v.getAuthorName());
        respDto.setPicUrl(v.getPicUrl());
        respDto.setBookDesc(v.getBookDesc());
        respDto.setLastChapterName(v.getLastChapterName());
        respDto.setLastChapterUpdateTime(v.getLastChapterUpdateTime());
        respDto.setWordCount(v.getWordCount());
        return respDto;
    }

}
