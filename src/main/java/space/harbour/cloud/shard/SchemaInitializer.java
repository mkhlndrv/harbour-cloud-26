package space.harbour.cloud.shard;

import java.sql.Connection;

import javax.sql.DataSource;

import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

/**
 * Creates the payment table on every shard and the request table on the meta
 * shard at startup. The DDL is idempotent (CREATE TABLE IF NOT EXISTS), and we
 * retry the connection for a little while because the Postgres containers may
 * still be starting when the application context comes up.
 */
@Component
public class SchemaInitializer {

	private static final Resource SHARD_DDL = new ClassPathResource("schema-shard.sql");
	private static final Resource META_DDL = new ClassPathResource("schema-meta.sql");

	private final ShardManager shards;

	public SchemaInitializer(ShardManager shards) {
		this.shards = shards;
	}

	@PostConstruct
	public void init() {
		for (int i = 0; i < shards.count(); i++) {
			runScript(shards.dataSource(i), SHARD_DDL);
		}
		runScript(shards.meta(), META_DDL);
	}

	private void runScript(DataSource dataSource, Resource script) {
		RuntimeException last = null;
		for (int attempt = 1; attempt <= 30; attempt++) {
			try (Connection connection = dataSource.getConnection()) {
				ScriptUtils.executeSqlScript(connection, script);
				return;
			}
			catch (Exception ex) {
				last = new IllegalStateException("schema init failed for " + script.getFilename(), ex);
				sleep(1000);
			}
		}
		throw last;
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}
}
