package space.harbour.cloud.shard;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Static sharding configuration. The payment table is spread across the JDBC
 * URLs in {@link #urls}; request metadata lives on the {@link #metaIndex} shard.
 * Changing the number of shards means editing this list - there is no resharding.
 */
@ConfigurationProperties(prefix = "shards")
public class ShardProperties {

	private List<String> urls = new ArrayList<>();
	private String username = "postgres";
	private String password = "postgres";
	private int metaIndex = 0;

	public List<String> getUrls() {
		return urls;
	}

	public void setUrls(List<String> urls) {
		this.urls = urls;
	}

	public String getUsername() {
		return username;
	}

	public void setUsername(String username) {
		this.username = username;
	}

	public String getPassword() {
		return password;
	}

	public void setPassword(String password) {
		this.password = password;
	}

	public int getMetaIndex() {
		return metaIndex;
	}

	public void setMetaIndex(int metaIndex) {
		this.metaIndex = metaIndex;
	}
}
