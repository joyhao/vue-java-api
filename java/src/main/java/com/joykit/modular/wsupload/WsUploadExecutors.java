package com.joykit.modular.wsupload;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WsUploadExecutors {
    private static ExecutorService pool(String name, int threads, int queue) {
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queue), task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }
    @Bean(name = "wsUploadExecutor", destroyMethod = "shutdown")
    public ExecutorService uploadExecutor() { return pool("ws-upload-io", 4, 24); }
    @Bean(name = "wsUploadCleanupExecutor", destroyMethod = "shutdown")
    public ExecutorService cleanupExecutor() { return pool("ws-upload-cleanup", 1, 1); }
}
