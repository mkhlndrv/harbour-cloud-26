package space.harbour.cloud.shard;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShardRouterTest {

	@Test
	void mapsEveryKeyIntoRange() {
		for (int i = 0; i < 1000; i++) {
			int shard = ShardRouter.indexFor("card-" + i, 4);
			assertThat(shard).isBetween(0, 3);
		}
	}

	@Test
	void isDeterministic() {
		assertThat(ShardRouter.indexFor("card-123", 3))
				.isEqualTo(ShardRouter.indexFor("card-123", 3));
	}

	@Test
	void spreadsKeysAcrossShards() {
		Map<Integer, Integer> counts = new HashMap<>();
		for (int i = 0; i < 600; i++) {
			counts.merge(ShardRouter.indexFor("card-" + i, 2), 1, Integer::sum);
		}
		// both shards should get a healthy share, not everything on one
		assertThat(counts).hasSize(2);
		assertThat(counts.get(0)).isGreaterThan(150);
		assertThat(counts.get(1)).isGreaterThan(150);
	}
}
