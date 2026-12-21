package com.flashforge.shared.persistence;

import java.util.Map;

import javax.sql.DataSource;

import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import com.flashforge.shared.worker.WorkerThreads;

/**
 * Hands out worker-pool connections on worker threads and HTTP-pool connections everywhere else
 * (Architecture.md §9.4).
 *
 * <p>The choice is made when a connection is taken. A transaction takes its connection when it begins and
 * keeps it until it ends, so every statement of one transaction runs on the same connection of one pool,
 * and repositories need no knowledge of which pool that is.
 */
final class PoolRoutingDataSource extends AbstractRoutingDataSource {

    private enum Pool {
        HTTP, WORKER
    }

    PoolRoutingDataSource(DataSource http, DataSource worker) {
        setTargetDataSources(Map.of(Pool.HTTP, http, Pool.WORKER, worker));
        setLenientFallback(false);
    }

    @Override
    protected Object determineCurrentLookupKey() {
        return WorkerThreads.isCurrent() ? Pool.WORKER : Pool.HTTP;
    }
}
