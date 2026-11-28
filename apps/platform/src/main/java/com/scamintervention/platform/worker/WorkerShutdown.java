package com.scamintervention.platform.worker;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/** Stop listeners in parallel and jobs immediately, under ONE shared shutdown budget. */
@Component
@Profile("worker")
public class WorkerShutdown implements SmartLifecycle, ApplicationListener<ContextClosedEvent> {
    private final RabbitListenerEndpointRegistry listeners;
    private final ThreadPoolTaskScheduler scheduler;
    private volatile boolean running;
    private volatile boolean stopping;
    private volatile boolean closing;
    private final ApplicationContext context;

    public WorkerShutdown(RabbitListenerEndpointRegistry listeners,ThreadPoolTaskScheduler scheduler,ApplicationContext context) {
        this.listeners=listeners;
        this.scheduler=scheduler;
        this.context=context;
    }
    public boolean stopping() { return stopping; }
    @Override public void start() { if (!closing) { stopping=false; running=true; } }
    @Override public void onApplicationEvent(ContextClosedEvent event) {
        if (event.getApplicationContext()==context) { closing=true; stopping=true; }
    }
    @Override public boolean isRunning() { return running; }
    @Override public int getPhase() { return Integer.MAX_VALUE; }
    @Override public void stop() {
        stopping=true;
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(19);
        var pool=scheduler.getScheduledThreadPoolExecutor();
        // Lifecycle stop can also mean a temporary context pause. Only destroy the pool on close.
        // Current bounded transactions finish, then the job observes stopping and releases its lease.
        // Interrupting a JDBC job here could prevent the lock provider from releasing its lease.
        if (closing) pool.shutdown();
        var containers=listeners.getListenerContainers();
        var stopped=new CountDownLatch(containers.size());
        containers.forEach(container -> {
            if (container instanceof AbstractMessageListenerContainer amqp) {
                amqp.setForceStop(true);
                amqp.setForceCloseChannel(true);
                amqp.setShutdownTimeout(Math.max(1,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime())));
            }
            container.stop(stopped::countDown);
        });
        try {
            stopped.await(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
            if (closing) pool.awaitTermination(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        running=false;
    }
    @Override public void stop(Runnable callback) { try { stop(); } finally { callback.run(); } }
}
