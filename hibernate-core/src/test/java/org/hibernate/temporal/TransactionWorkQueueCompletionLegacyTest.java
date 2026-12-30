package org.hibernate.temporal;

import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;
import static org.hibernate.cfg.JdbcSettings.AUTOCOMMIT;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.hibernate.cfg.TransactionSettings.ALLOW_UPDATE_OUTSIDE_TRANSACTION;

@ServiceRegistry(settings = {
		@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"),
		@Setting(name = AUTOCOMMIT, value = "true"),
		@Setting(name = ALLOW_UPDATE_OUTSIDE_TRANSACTION, value = "true"),
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = CHANGESET_ID_SUPPLIER, value = TemporalSharedTransactionHistoryTest.SUPPLIER)
})
class TransactionWorkQueueCompletionLegacyTest extends TransactionWorkQueueCompletionTest {
}
