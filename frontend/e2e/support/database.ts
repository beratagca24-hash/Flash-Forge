import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

/**
 * The database of the isolated test stack, for states that no endpoint can create on purpose. The
 * container name holds the name of the stack, so the development database is never reached.
 */
const CONTAINER = `flashforge-${process.env.E2E_STACK ?? 'e2e'}-postgres-1`;
const PSQL = ['psql', '-U', 'flashforge', '-d', 'flashforge', '-v', 'ON_ERROR_STOP=1', '-tA', '-c'];
const run = promisify(execFile);

/** Runs statements and returns the rows as lines of values that are separated by "|". */
export async function sql(statements: string): Promise<string[]> {
  const { stdout } = await run('docker', ['exec', CONTAINER, ...PSQL, statements]);
  return stdout.split('\n').filter((line) => line !== '');
}

const LOCK = 'SELECT pg_sleep(90)';

/**
 * Lets every write to a table fail with a lock timeout while the action runs. Reading still works.
 */
export async function withLockedTable(table: string, action: () => Promise<void>): Promise<void> {
  // Ends with an error, because the session is terminated below.
  const lock = sql(`BEGIN; LOCK TABLE ${table} IN EXCLUSIVE MODE; ${LOCK}`).catch(() => undefined);
  try {
    await waitForRow(
      `SELECT 1 FROM pg_locks WHERE relation = '${table}'::regclass AND mode = 'ExclusiveLock' AND granted`,
    );
    await action();
  } finally {
    await sql(
      `SELECT pg_terminate_backend(pid) FROM pg_stat_activity
        WHERE query LIKE '%${LOCK}%' AND pid <> pg_backend_pid()`,
    );
    await lock;
  }
}

/** Waits until the query has a result. */
export async function waitForRow(query: string, timeoutMs = 45_000): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while ((await sql(query)).length === 0) {
    if (Date.now() > deadline) {
      throw new Error(`No row in time for: ${query}`);
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
}
