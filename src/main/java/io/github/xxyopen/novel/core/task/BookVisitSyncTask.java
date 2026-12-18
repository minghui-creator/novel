package io.github.xxyopen.novel.core.task;

import io.github.xxyopen.novel.manager.redis.BookVisitRankManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 点击量同步定时任务
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BookVisitSyncTask implements ApplicationRunner {

    private final BookVisitRankManager bookVisitRankManager;

    /**
     * 启动时：如果 ZSet 为空，就从数据库灌入初始点击量
     */
    @Override
    public void run(ApplicationArguments args) {
        bookVisitRankManager.initRankIfAbsent();
    }

    /**
     * 每 5 分钟执行一次：脏数据落库 + 刷新榜单快照
     * fixedDelay：上一次执行结束 5 分钟后再执行
     * initialDelay：应用启动 1 分钟后开始第一次
     */
    @Scheduled(fixedDelay = 5 * 60 * 1000, initialDelay = 60 * 1000)
    public void syncVisitRank() {
        try {
            bookVisitRankManager.snapshotRank();
        } catch (Exception e) {
            log.error("点击量同步任务执行失败", e);
        }
    }
}
