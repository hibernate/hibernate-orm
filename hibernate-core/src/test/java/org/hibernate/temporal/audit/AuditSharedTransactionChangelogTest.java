package org.hibernate.temporal.audit;

import org.hibernate.testing.orm.junit.DomainModel;

@DomainModel(annotatedClasses = {
		AuditSharedTransactionTest.SharedEntity.class,
		AuditSharedTransactionTest.IdentityEntity.class,
		AuditSharedTransactionTest.PlainEntity.class,
		RevChangesTrackingTest.TrackingRevisionInfo.class
})
class AuditSharedTransactionChangelogTest extends AuditSharedTransactionTest {
}
