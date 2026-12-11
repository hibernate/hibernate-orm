package org.hibernate.temporal.audit;

import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

class AuditCollectionBatchingLegacyTest extends AuditCollectionBatchingTest {
	@Override
	public StandardServiceRegistry produceServiceRegistry(StandardServiceRegistryBuilder builder) {
		return super.produceServiceRegistry( builder.applySetting( FLUSH_QUEUE_TYPE, "legacy" ) );
	}
}
