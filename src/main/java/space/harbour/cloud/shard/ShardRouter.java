package space.harbour.cloud.shard;

import org.springframework.stereotype.Component;

/**
 * Maps a shard key (the loyalty card id) to a shard index. Uses an FNV-1a hash
 * so the distribution is even and stable across JVMs - the same card always
 * lands on the same shard, which is what makes the static sharding work.
 */
@Component
public class ShardRouter {

	private final int shardCount;

	public ShardRouter(ShardManager shardManager) {
		this.shardCount = shardManager.count();
	}

	public int indexFor(String shardKey) {
		return indexFor(shardKey, shardCount);
	}

	public int shardCount() {
		return shardCount;
	}

	/** Pure routing function, exposed for testing without a live ShardManager. */
	public static int indexFor(String shardKey, int shardCount) {
		return Math.floorMod(fnv1a(shardKey), shardCount);
	}

	private static int fnv1a(String key) {
		int hash = 0x811c9dc5;
		for (int i = 0; i < key.length(); i++) {
			hash ^= key.charAt(i);
			hash *= 0x01000193;
		}
		return hash;
	}
}
