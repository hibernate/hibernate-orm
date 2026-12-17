package org.hibernate.orm.test.bytecode.enhancement.lazy;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;

import org.hibernate.annotations.NaturalId;
import org.hibernate.testing.bytecode.enhancement.EnhancementOptions;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		LazyBasicNaturalIdSnapshotTest.SimpleEntity.class,
		LazyBasicNaturalIdSnapshotTest.CompoundEntity.class
})
@SessionFactory
@BytecodeEnhanced
@EnhancementOptions(lazyLoading = true)
@JiraKey("HHH-21328")
public class LazyBasicNaturalIdSnapshotTest {
	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void simpleSnapshotContainsLazyBasicValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new SimpleEntity();
			entity.id = 1L;
			entity.code = "code";
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( SimpleEntity.class );
			assertThat( persister.getNaturalIdentifierSnapshot( 1L, session ) ).isEqualTo( "code" );
		} );
	}

	@Test
	void compoundSnapshotContainsLazyBasicValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var entity = new CompoundEntity();
			entity.id = 1L;
			entity.code = "code";
			entity.sequenceNumber = 2;
			session.persist( entity );
		} );
		scope.inTransaction( session -> {
			final var persister = session.getFactory().getMappingMetamodel().getEntityDescriptor( CompoundEntity.class );
			assertThat( (Object[]) persister.getNaturalIdentifierSnapshot( 1L, session ) ).containsExactly( "code", 2 );
		} );
	}

	@Entity(name = "LazyBasicSimpleNaturalId")
	public static class SimpleEntity {
		@Id
		Long id;
		@NaturalId
		@Basic(fetch = FetchType.LAZY)
		String code;
	}

	@Entity(name = "LazyBasicCompoundNaturalId")
	public static class CompoundEntity {
		@Id
		Long id;
		@NaturalId
		@Basic(fetch = FetchType.LAZY)
		String code;
		@NaturalId
		int sequenceNumber;
	}
}
