package space.harbour.cloud.bulk;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import space.harbour.cloud.shard.ShardProperties;

/**
 * Turns on scheduling for the async worker and binds the shard properties,
 * keeping these concerns out of the application's main class.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(ShardProperties.class)
public class BulkConfig {
}
