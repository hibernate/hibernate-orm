package org.hibernate.temporal.lazy;

import java.util.List;

import jakarta.persistence.Basic;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Version;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Temporal;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.AuxiliaryMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.metamodel.mapping.internal.TemporalMappingImpl;
import org.hibernate.persister.entity.AbstractEntityPersister;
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
import static jakarta.persistence.InheritanceType.TABLE_PER_CLASS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.Hibernate.isPropertyInitialized;
import static org.hibernate.Hibernate.unproxy;
import static org.hibernate.boot.model.internal.TemporalHelper.ROW_END;
import static org.hibernate.boot.model.internal.TemporalHelper.ROW_START;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;

/// Exercises table-per-class loading when a subclass has its own auxiliary inclusion policy.
@BytecodeEnhanced(testEnhancedClasses = {
		TablePerClassAuxiliaryInclusionTest.Base.class,
		TablePerClassAuxiliaryInclusionTest.Child.class
})
@DomainModel
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = CHANGESET_ID_SUPPLIER,
				value = "org.hibernate.temporal.lazy.TablePerClassAuxiliaryInclusionTest$ChangesetIds")
})
class TablePerClassAuxiliaryInclusionTest implements DomainModelProducer {
	private Object firstChangeset;

	@Override
	public MetadataImplementor produceModel(StandardServiceRegistry registry) {
		final var model = (MetadataImplementor) new MetadataSources( registry )
				.addAnnotatedClass( Base.class )
				.addAnnotatedClass( Child.class )
				.addAnnotatedClass( SharedDetails.class )
				.addAnnotatedClass( DetailedSharedDetails.class )
				.buildMetadata();
		model.getEntityBinding( Base.class.getName() ).getRootClass()
				.setStateManagementType( PerTypeHistory.class );
		return model;
	}

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		firstChangeset = scope.fromTransaction( session -> {
			final var base = new Base();
			base.id = 1;
			base.title = "base";
			base.rootOnly = "base only";
			base.priority = 7;
			base.count = 8;
			base.lazyChildOnly = "base child value";
			base.lazyRootOnly = "base lazy value";
			base.details.childLabel = "base child label";
			base.rootDetails.rootLabel = "base root label";
			base.shared.childText = "base child text";
			base.shared.rootText = "base root text";
			base.shared.childNumber = 21;
			base.shared.rootNumber = 22;
			session.persist( base );
			final var child = new Child();
			child.id = 2;
			child.title = "first title";
			child.rootOnly = "first root value";
			child.priority = 9;
			child.count = 11;
			child.lazyChildOnly = "first lazy value";
			child.lazyRootOnly = "first excluded lazy value";
			child.details.childLabel = "first child label";
			child.rootDetails.rootLabel = "first root label";
			child.shared = new DetailedSharedDetails();
			((DetailedSharedDetails) child.shared).extra = "first extra";
			child.shared.childText = "first child text";
			child.shared.rootText = "first root text";
			child.shared.childNumber = 23;
			child.shared.rootNumber = 24;
			child.note = "first note";
			session.persist( child );
			base.related = child;
			return session.getCurrentChangesetIdentifier();
		} );
		scope.inTransaction( session -> {
			final var child = session.find( Child.class, 2 );
			child.title = "current title";
			child.rootOnly = "current root value";
			child.priority = 10;
			child.count = 12;
			child.lazyChildOnly = "current lazy value";
			child.lazyRootOnly = "current excluded lazy value";
			child.details.childLabel = "current child label";
			child.rootDetails.rootLabel = "current root label";
			((DetailedSharedDetails) child.shared).extra = "current extra";
			child.shared.childText = "current child text";
			child.shared.rootText = "current root text";
			child.shared.childNumber = 25;
			child.shared.rootNumber = 26;
			child.note = "current note";
		} );
	}

	@AfterAll
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void subclassHasOwnInclusionPolicy(SessionFactoryScope scope) {
		final var mappings = scope.getSessionFactory().getMappingMetamodel();
		final var base = mappings.getEntityDescriptor( Base.class );
		final var child = mappings.getEntityDescriptor( Child.class );
		final var note = child.findAttributeMapping( "note" );
		assertThat( child.getAuxiliaryMapping() ).isNotSameAs( base.getAuxiliaryMapping() );
		assertThat( base.getAuxiliaryMapping().isAttributeIncluded( note ) ).isFalse();
		assertThat( child.getAuxiliaryMapping().isAttributeIncluded( note ) ).isTrue();
		for ( var name : List.of( "title", "count", "lazyChildOnly", "details" ) ) {
			final var attribute = child.findAttributeMapping( name );
			assertThat( base.getAuxiliaryMapping().isAttributeIncluded( attribute ) ).isFalse();
			assertThat( child.getAuxiliaryMapping().isAttributeIncluded( attribute ) ).isTrue();
		}
		for ( var name : List.of( "rootOnly", "priority", "lazyRootOnly", "rootDetails", "version" ) ) {
			final var attribute = child.findAttributeMapping( name );
			assertThat( base.getAuxiliaryMapping().isAttributeIncluded( attribute ) ).isTrue();
			assertThat( child.getAuxiliaryMapping().isAttributeIncluded( attribute ) ).isFalse();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void historicalQueryUsesSubclassInclusion(SessionFactoryScope scope) {
		for ( var hql : queries() ) {
			try (var session = scope.getSessionFactory().withOptions().atChangeset( firstChangeset ).openSession()) {
				final var result = session.createSelectionQuery( hql, Base.class ).getSingleResult();
				assertHistoricalChild( result );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void historicalPolymorphicQueryUsesEachInclusionPolicy(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( firstChangeset ).openSession()) {
			final var results = session.createSelectionQuery( "from Base order by id", Base.class ).getResultList();
			assertThat( results ).hasSize( 2 );
			final var base = results.get( 0 );
			assertThat( base ).isExactlyInstanceOf( Base.class );
			assertThat( base.title ).isNull();
			assertThat( base.count ).isZero();
			assertThat( base.rootOnly ).isEqualTo( "base only" );
			assertThat( base.priority ).isEqualTo( 7 );
			assertThat( base.lazyChildOnly ).isNull();
			assertThat( base.lazyRootOnly ).isEqualTo( "base lazy value" );
			assertThat( base.details ).isNull();
			assertThat( base.rootDetails.rootLabel ).isEqualTo( "base root label" );
			assertThat( base.version ).isNotNull();
			assertThat( base.shared.childText ).isNull();
			assertThat( base.shared.childNumber ).isZero();
			assertThat( base.shared.rootText ).isEqualTo( "base root text" );
			assertThat( base.shared.rootNumber ).isEqualTo( 22 );
			assertHistoricalChild( results.get( 1 ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void historicalLoadUsesConcreteInclusionPolicy(SessionFactoryScope scope) {
		for ( var type : List.of( Base.class, Child.class ) ) {
			try (var session = scope.getSessionFactory().withOptions().atChangeset( firstChangeset ).openSession()) {
				final var result = session.find( type, 2 );
				assertHistoricalChild( result );
				assertThat( session.getPersistenceContextInternal().getEntry( result ).getVersion() ).isNull();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinedEntityUsesConcreteInclusionPolicy(SessionFactoryScope scope) {
		final var hql = "from Base b join fetch b.related where b.id = 1";
		try (var session = scope.getSessionFactory().withOptions().atChangeset( firstChangeset ).openSession()) {
			final var result = session.createSelectionQuery( hql, Base.class ).getSingleResult();
			assertHistoricalChild( result.related );
		}
		scope.inSession( session -> {
			final var result = session.createSelectionQuery( hql, Base.class ).getSingleResult();
			assertThat( result.related.title ).isEqualTo( "current title" );
			assertThat( result.related.rootOnly ).isEqualTo( "current root value" );
			assertThat( result.related.shared.childText ).isEqualTo( "current child text" );
			assertThat( result.related.shared.rootText ).isEqualTo( "current root text" );
		} );
	}

	private static void assertHistoricalChild(Base result) {
		result = (Base) unproxy( result );
		assertThat( result ).isInstanceOf( Child.class );
		assertThat( result.title ).isEqualTo( "first title" );
		assertThat( result.count ).isEqualTo( 11 );
		assertThat( result.rootOnly ).isNull();
		assertThat( result.priority ).isZero();
		assertThat( isPropertyInitialized( result, "lazyChildOnly" ) ).isFalse();
		assertThat( result.lazyChildOnly ).isEqualTo( "first lazy value" );
		assertThat( result.lazyRootOnly ).isNull();
		assertThat( result.details.childLabel ).isEqualTo( "first child label" );
		assertThat( result.rootDetails ).isNull();
		assertThat( result.version ).isNull();
		assertThat( result.shared.childText ).isEqualTo( "first child text" );
		assertThat( result.shared.childNumber ).isEqualTo( 23 );
		assertThat( result.shared.rootText ).isNull();
		assertThat( result.shared.rootNumber ).isZero();
		assertThat( result.shared ).isInstanceOf( DetailedSharedDetails.class );
		assertThat( ((DetailedSharedDetails) result.shared).extra ).isEqualTo( "first extra" );
		assertThat( ((Child) result).note ).isEqualTo( "first note" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void currentQueryIncludesAllAttributes(SessionFactoryScope scope) {
		for ( var hql : queries() ) {
			scope.inSession( session -> {
				final var result = session.createSelectionQuery( hql, Base.class ).getSingleResult();
				assertThat( result ).isInstanceOf( Child.class );
				assertThat( result.title ).isEqualTo( "current title" );
				assertThat( result.count ).isEqualTo( 12 );
				assertThat( result.rootOnly ).isEqualTo( "current root value" );
				assertThat( result.priority ).isEqualTo( 10 );
				assertThat( result.lazyChildOnly ).isEqualTo( "current lazy value" );
				assertThat( result.lazyRootOnly ).isEqualTo( "current excluded lazy value" );
				assertThat( result.details.childLabel ).isEqualTo( "current child label" );
				assertThat( result.rootDetails.rootLabel ).isEqualTo( "current root label" );
				assertThat( result.version ).isNotNull();
				assertThat( result.shared.childText ).isEqualTo( "current child text" );
				assertThat( result.shared.childNumber ).isEqualTo( 25 );
				assertThat( result.shared.rootText ).isEqualTo( "current root text" );
				assertThat( result.shared.rootNumber ).isEqualTo( 26 );
				assertThat( ((DetailedSharedDetails) result.shared).extra ).isEqualTo( "current extra" );
				assertThat( ((Child) result).note ).isEqualTo( "current note" );
			} );
		}
	}

	private static List<String> queries() {
		return List.of(
				"from Child",
				"from Base b where b.id = 2",
				"from Base b where type(b) = Child",
				"from Base b where treat(b as Child).note is not null"
		);
	}

	@Temporal
	@Entity(name = "Base")
	@Inheritance(strategy = TABLE_PER_CLASS)
	static class Base {
		@Id
		int id;
		String title;
		String rootOnly;
		int priority;
		int count;
		@Basic(fetch = LAZY)
		String lazyChildOnly;
		@Basic(fetch = LAZY)
		String lazyRootOnly;
		@Embedded
		Details details = new Details();
		@Embedded
		RootDetails rootDetails = new RootDetails();
		@Embedded
		SharedDetails shared = new SharedDetails();
		@Version
		Integer version;
		@ManyToOne(fetch = LAZY)
		Base related;
	}

	@Embeddable
	static class Details {
		String childLabel;
	}

	@Embeddable
	static class RootDetails {
		String rootLabel;
	}

	@Embeddable
	@DiscriminatorColumn(name = "shared_kind")
	@DiscriminatorValue("shared")
	static class SharedDetails {
		String childText;
		String rootText;
		int childNumber;
		int rootNumber;
	}

	@Embeddable
	@DiscriminatorValue("detailed")
	static class DetailedSharedDetails extends SharedDetails {
		String extra;
	}

	@Entity(name = "Child")
	static class Child extends Base {
		String note;
	}

	public static class PerTypeHistory implements StateManagement {
		public static final StateManagement INSTANCE = new PerTypeHistory();

		@Override
		public AuxiliaryMapping createAuxiliaryMapping(
				EntityPersister persister,
				RootClass root,
				AuxiliaryMappingCreationContext context
		) {
			final var entity = (AbstractEntityPersister) persister;
			final var tableName = entity.determineTableName( root.getAuxiliaryTable() );
			final var dialect = context.getCreationContext().getDialect();
			final var columns = List.of(
					root.getAuxiliaryColumn( ROW_START ).getQuotedName( dialect ),
					root.getAuxiliaryColumn( ROW_END ).getQuotedName( dialect )
			);
			final var tables = entity.auxiliaryTableExpressions( root, columns, context );
			return new TemporalMappingImpl( root, tableName, tables, context ) {
				@Override
				public boolean isAttributeIncluded(AttributeMapping attribute) {
					return !List.of( "note", "title", "count", "lazyChildOnly", "details", "childText", "childNumber" )
							.contains( attribute.getAttributeName() );
				}

				@Override
				public TemporalMapping forSubclass(
						EntityPersister subclassPersister,
						PersistentClass subclass,
						AuxiliaryMappingCreationContext creationProcess
				) {
					final var inherited = super.forSubclass( subclassPersister, subclass, creationProcess );
					return new TemporalMappingImpl( root, inherited.getTableName(), tables, creationProcess ) {
						@Override
						public boolean isAttributeIncluded(AttributeMapping attribute) {
							return !List.of( "rootOnly", "priority", "lazyRootOnly", "rootDetails", "version", "rootText", "rootNumber" )
									.contains( attribute.getAttributeName() );
						}

						@Override
						public List<String> getCopiedColumns(String originalTableName) {
							return inherited.getCopiedColumns( originalTableName );
						}
					};
				}
			};
		}

		@Override
		public AuxiliaryMapping createAuxiliaryMapping(
				PluralAttributeMapping attribute,
				Collection collection,
				AuxiliaryMappingCreationContext context
		) {
			return HistoryStateManagement.INSTANCE.createAuxiliaryMapping( attribute, collection, context );
		}

		@Override
		public void contributeRowRestrictions(EntityPersister entity, RowRestrictionCollector restrictions) {
			HistoryStateManagement.INSTANCE.contributeRowRestrictions( entity, restrictions );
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
