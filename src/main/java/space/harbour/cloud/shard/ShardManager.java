package space.harbour.cloud.shard;

import java.util.List;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.stereotype.Component;

/**
 * Owns one connection pool per shard. This is the only place that knows shards
 * are separate physical databases; everything else just asks for a shard's
 * {@link DataSource} by index. Built directly from {@link ShardProperties} so it
 * does not depend on Spring's single-datasource autoconfiguration.
 */
@Component
public class ShardManager implements AutoCloseable {

	private final List<HikariDataSource> dataSources;
	private final int metaIndex;

	public ShardManager(ShardProperties properties) {
		this.dataSources = properties.getUrls().stream()
				.map(url -> pool(url, properties))
				.toList();
		if (dataSources.isEmpty()) {
			throw new IllegalStateException("no shards configured (set shards.urls)");
		}
		int meta = properties.getMetaIndex();
		if (meta < 0 || meta >= dataSources.size()) {
			throw new IllegalStateException("shards.meta-index " + meta + " is out of range");
		}
		this.metaIndex = meta;
	}

	private static HikariDataSource pool(String url, ShardProperties properties) {
		HikariConfig config = new HikariConfig();
		config.setJdbcUrl(url);
		config.setUsername(properties.getUsername());
		config.setPassword(properties.getPassword());
		config.setMaximumPoolSize(4);
		config.setPoolName("shard-" + url.hashCode());
		return new HikariDataSource(config);
	}

	public int count() {
		return dataSources.size();
	}

	public DataSource dataSource(int index) {
		return dataSources.get(index);
	}

	public DataSource meta() {
		return dataSources.get(metaIndex);
	}

	public int metaIndex() {
		return metaIndex;
	}

	@Override
	public void close() {
		dataSources.forEach(HikariDataSource::close);
	}
}
