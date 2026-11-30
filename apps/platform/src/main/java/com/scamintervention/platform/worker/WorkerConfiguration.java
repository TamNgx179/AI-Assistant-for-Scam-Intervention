package com.scamintervention.platform.worker;

import javax.sql.DataSource;
import com.scamintervention.platform.config.WorkerProperties;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods=false)
@Profile("worker")
public class WorkerConfiguration {
    @Bean
    SimpleRabbitListenerContainerFactory readModelListenerFactory(ConnectionFactory connection,WorkerProperties props) {
        var factory=new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connection);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(5);
        factory.setConcurrentConsumers(props.consumers());
        factory.setMaxConcurrentConsumers(props.consumers());
        factory.setDefaultRequeueRejected(false);
        factory.setContainerCustomizer(container -> {
            container.setShutdownTimeout(18000L);
            container.setForceStop(true);
            container.setForceCloseChannel(true);
        });
        return factory;
    }

    @Bean
    LockingTaskExecutor workerLockExecutor(DataSource dataSource) {
        var provider=new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource)).usingDbTime().build());
        return new DefaultLockingTaskExecutor(provider);
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler=new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("worker-job-");
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.setAwaitTerminationSeconds(0);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
