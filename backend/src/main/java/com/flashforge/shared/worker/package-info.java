/**
 * Infrastructure shared by background workers: their scheduler, the marking of its threads,
 * {@link com.flashforge.shared.worker.PeriodicWorker}, which runs a worker's rounds on that scheduler, and the
 * lease settings and tokens of the workers that own records across external calls
 * ({@link com.flashforge.shared.worker.WorkerLeaseProperties}, {@link com.flashforge.shared.worker.LeaseTokens}).
 */
package com.flashforge.shared.worker;
