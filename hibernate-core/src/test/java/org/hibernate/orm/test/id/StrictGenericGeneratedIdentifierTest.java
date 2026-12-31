package org.hibernate.orm.test.id;

import org.hibernate.cfg.JpaComplianceSettings;

import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.Setting;

@Jpa(annotatedClasses = {
		GenericGeneratedIdentifierTest.UuidEntity.class,
		GenericGeneratedIdentifierTest.UuidDescendant.class,
		GenericGeneratedIdentifierTest.NumericEntity.class,
		GenericGeneratedIdentifierTest.ExplicitUuidEntity.class
}, integrationSettings = @Setting(name = JpaComplianceSettings.JPA_ID_GENERATOR_GLOBAL_SCOPE_COMPLIANCE, value = "true"))
class StrictGenericGeneratedIdentifierTest extends GenericGeneratedIdentifierTest {
}
