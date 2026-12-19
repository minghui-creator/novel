package io.github.xxyopen.novel.core.config;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 业务线程池配置
 */
@Configuration
public class ThreadPoolConfig {

    /**
     * 详情页聚合查询专用线程池（IO 密集型：查缓存、查库）
     */
    @Bean("detailQueryExecutor")
    public ThreadPoolTaskExecutor detailQueryExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);      // 常驻线程数
        executor.setMaxPoolSize(16);      // 队列满后最多扩到多少
        executor.setQueueCapacity(100);   // 等待队列长度
        executor.setKeepAliveSeconds(60); // 超出核心数的线程空闲多久回收
        executor.setThreadNamePrefix("detail-query-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
