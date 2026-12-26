package org.hibernate.temporal.lazy;

import java.util.ArrayList;
import java.util.Set;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.LazyGroup;
import org.hibernate.annotations.Temporal;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.AuxiliaryMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.internal.HistoryStateManagement;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.persister.state.spi.RowRestrictionCollector;
import org.hibernate.persister.state.spi.StateManagement;
import org.hibernate.persister.state.spi.StateManagementGraphIntegration;
import org.hibernate.persister.state.spi.StateManagementLegacyIntegration;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelProducer;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static jakarta.persistence.FetchType.LAZY;
import static org.hibernate.Hibernate.isPropertyInitialized;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;
import static org.assertj.core.api.Assertions.assertThat;

/// Exercises attribute inclusion supplied by a history strategy without an audit mapping.
@BytecodeEnhanced
@DomainModel
@SessionFactory(useCollectingStatementObserver = true)
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = CHANGESET_ID_SUPPLIER,
				value = "org.hibernate.temporal.lazy.AuxiliaryAttributeInclusionTest$ChangesetIds")
})
@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
class AuxiliaryAttributeInclusionTest implements DomainModelProducer {
	private Object firstChangeset;

	@Override
	public MetadataImplementor produceModel(StandardServiceRegistry serviceRegistry) {
		final var metadata = (MetadataImplementor) new MetadataSources( serviceRegistry )
				.addAnnotatedClass( Document.class )
				.buildMetadata();
		metadata.getEntityBinding( Document.class.getName() ).getRootClass()
				.setStateManagementType( PartialHistoryStateManagement.class );
		return metadata;
	}

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		firstChangeset = scope.fromTransaction( session -> {
			final var document = new Document();
			document.id = 1;
			document.body = "first draft";
			document.note = "private note";
			document.priority = 7;
			document.isolated = 9;
			document.privateTitle = "private title";
			document.details = new Details();
			document.details.label = "public label";
			document.details.note = "private label";
			session.persist( document );
			return session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session -> session.find( Document.class, 1 ).body = "final draft" );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void nestedAuxiliarySelections(SessionFactoryScope scope) {
		final var entity = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Document.class );
		assertThat( entity.getAuditMapping() ).isNull();
		final var columns = new ArrayList<String>();
		entity.getAuxiliaryMapping().forEachSelectable(
				entity.findAttributeMapping( "details" ),
				selectable -> columns.add( selectable.getSelectionExpression() )
		);
		assertThat( columns ).containsExactly( "label" );
	}

	@Test
	void lazyGroupUsesAuxiliaryInclusion(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( firstChangeset ).openSession()) {
			final var document = session.find( Document.class, 1 );
			assertThat( isPropertyInitialized( document, "body" ) ).isFalse();
			assertThat( document.note ).isNull();
			assertThat( document.priority ).isZero();
			assertThat( document.details.label ).isEqualTo( "public label" );
			assertThat( document.details.note ).isNull();
			document.note = "local value";
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThat( document.body ).isEqualTo( "first draft" );
			observer.assertStatements().hasSize( 1 );
			observer.assertQuery( 0 ).doesNotContain( "note", "priority" );
			assertThat( document.note ).isEqualTo( "local value" );
		}
	}

	@Test
	void omittedAttributesRequireNoSelections(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( firstChangeset ).openSession()) {
			final var document = session.find( Document.class, 1 );
			final var initializer = (LazyPropertyInitializer) session.getEntityPersister( null, document );
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			// Exercise the lazy-loading entry point even when the initial fetch supplied a default.
			assertThat( initializer.initializeLazyProperty( "isolated", document, session ) ).isEqualTo( 0 );
			assertThat( initializer.initializeLazyProperty( "privateTitle", document, session ) ).isNull();
			observer.assertStatements().isEmpty();
		}
	}

	@Test
	void currentStateIncludesAllAttributes(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var document = session.find( Document.class, 1 );
			assertThat( isPropertyInitialized( document, "body" ) ).isFalse();
			assertThat( document.body ).isEqualTo( "final draft" );
			assertThat( document.note ).isEqualTo( "private note" );
			assertThat( document.priority ).isEqualTo( 7 );
			assertThat( document.isolated ).isEqualTo( 9 );
			assertThat( document.privateTitle ).isEqualTo( "private title" );
			assertThat( document.details.note ).isEqualTo( "private label" );
		} );
	}

	@Entity(name = "InclusionDocument")
	@Temporal
	static class Document {
		@Id
		int id;
		String privateTitle;
		@Basic(fetch = LAZY)
		String body;
		@Basic(fetch = LAZY)
		String note;
		@Basic(fetch = LAZY)
		int priority;
		@Basic(fetch = LAZY)
		@LazyGroup("isolated")
		int isolated;
		@Embedded
		Details details;
	}

	@Embeddable
	static class Details {
		String label;
		@Column(name = "detail_note")
		String note;
	}

	public static class PartialHistoryStateManagement implements StateManagement {
		public static final StateManagement INSTANCE = new PartialHistoryStateManagement();

		@Override
		public AuxiliaryMapping createAuxiliaryMapping(
				EntityPersister persister,
				RootClass bootDescriptor,
				AuxiliaryMappingCreationContext creationContext
		) {
			final var tableName = creationContext.getCreationContext().getSqlStringGenerationContext()
					.format( bootDescriptor.getAuxiliaryTable().getQualifiedTableName() );
			return new TemporalMappingImpl( bootDescriptor, tableName, creationContext ) {
				@Override
				public boolean isAttributeIncluded(AttributeMapping attribute) {
					return !Set.of( "note", "priority", "isolated", "privateTitle" )
							.contains( attribute.getAttributeName() );
				}
			};
		}

		@Override
		public AuxiliaryMapping createAuxiliaryMapping(
				PluralAttributeMapping attribute,
				Collection bootDescriptor,
				AuxiliaryMappingCreationContext creationContext
		) {
			return HistoryStateManagement.INSTANCE.createAuxiliaryMapping( attribute, bootDescriptor, creationContext );
		}

		@Override
		public void contributeRowRestrictions(EntityPersister persister, RowRestrictionCollector restrictions) {
			HistoryStateManagement.INSTANCE.contributeRowRestrictions( persister, restrictions );
		}

		@Override
		public StateManagementGraphIntegration getGraphIntegration() {
			return HistoryStateManagement.INSTANCE.getGraphIntegration();
		}

		@Override
		public StateManagementLegacyIntegration getLegacyIntegration() {
			return HistoryStateManagement.INSTANCE.getLegacyIntegration();
		}
	}

	public static class ChangesetIds implements ChangesetIdentifierSupplier<Integer> {
		private int changeset;

		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++changeset;
		}
	}
}
