package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Formula;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that {@link Audited.Excluded @Audited.Excluded} properties
 * are correctly excluded from audit tables on both the write-side
 * (column not in audit table) and read-side (entity loads without
 * error, excluded property is null).
 */
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditExcludedPropertyTest.MyEntity.class,
		AuditExcludedPropertyTest.Product.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.AuditExcludedPropertyTest$TxIdSupplier"))
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuditExcludedPropertyTest {
	private static int currentTxId;

	public static class TxIdSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++currentTxId;
		}
	}

	@Audited
	@Entity(name = "MyEntity")
	static class MyEntity {
		@Id
		long id;
		String name;

		@Audited.Excluded
		String secret;

		@Formula("upper(name)")
		String upperName;

		@Audited.Excluded
		@Formula("upper(secret)")
		String upperSecret;

		@Audited.Excluded
		@Embedded
		Address address;

		@Embedded
		Details details;

		@Embedded
		Reference preferred;

		@ElementCollection
		Set<Reference> alternatives = new HashSet<>();

		@ElementCollection
		Map<ProductCode, String> descriptions = new HashMap<>();

		@Audited.Excluded
		@ElementCollection
		List<String> tags = new ArrayList<>();
	}

	@Audited
	@Entity(name = "Product")
	static class Product {
		@EmbeddedId
		ProductCode id;
		String name;
	}

	@Embeddable
	record ProductCode(String category, @Audited.Excluded Integer serialNo) {
	}

	@Embeddable
	record Reference(@Embedded ProductCode code) {
	}

	@Embeddable
	static class Address {
		String city;
		String street;
	}

	@Embeddable
	static class Details {
		String label;
		@Audited.Excluded
		String note;
		@Embedded
		Measurements measurements;
	}

	@Embeddable
	static class Measurements {
		Integer quantity;
		@Audited.Excluded
		int attempts;
	}

	private static MyEntity entityWithDetails(long id) {
		final var entity = new MyEntity();
		entity.id = id;
		entity.details = new Details();
		entity.details.label = "first";
		entity.details.note = "private";
		entity.details.measurements = new Measurements();
		entity.details.measurements.quantity = 3;
		entity.details.measurements.attempts = 4;
		return entity;
	}

	@BeforeClassTemplate
	void initData(SessionFactoryScope scope) {
		currentTxId = 0;
		// Rev 1: create entity
		scope.getSessionFactory().inTransaction( session -> {
			final var entity = entityWithDetails( 1L );
			entity.name = "visible";
			entity.secret = "hidden";
			final var addr = new Address();
			addr.city = "London";
			addr.street = "Baker St";
			entity.address = addr;
			final var product = new Product();
			product.id = new ProductCode( "book", 1 );
			product.name = "first";
			session.persist( product );
			final var other = new ProductCode( "book", 2 );
			entity.preferred = new Reference( product.id );
			entity.alternatives.add( entity.preferred );
			entity.alternatives.add( new Reference( other ) );
			entity.descriptions.put( product.id, "first" );
			entity.descriptions.put( other, "second" );
			entity.tags.add( "java" );
			entity.tags.add( "hibernate" );
			session.persist( entity );
			session.persist( entityWithDetails( 2L ) );
			session.persist( entityWithDetails( 3L ) );
			final var onlyExcluded = entityWithDetails( 4L );
			onlyExcluded.details.measurements.quantity = null;
			session.persist( onlyExcluded );
		} );
		// Rev 2: update entity
		scope.getSessionFactory().inTransaction( session -> {
			final var entity = session.find( MyEntity.class, 1L );
			entity.name = "updated";
			entity.secret = "changed-secret";
			entity.address.city = "Paris";
			entity.details.measurements.quantity = 5;
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void embeddedIdentifierIsComplete(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( revCreate ).openSession() ) {
			final var product = session.createSelectionQuery( "from Product", Product.class ).getSingleResult();
			assertNotNull( product );
			assertEquals( new ProductCode( "book", 1 ), product.id );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void collectionElementsAndMapKeysAreComplete(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( revCreate ).openSession() ) {
			final var entity = session.find( MyEntity.class, 1L );
			final var first = new ProductCode( "book", 1 );
			final var second = new ProductCode( "book", 2 );
			assertEquals( new ProductCode( "book", null ), entity.preferred.code() );
			assertEquals( Set.of( new Reference( first ), new Reference( second ) ), entity.alternatives );
			assertEquals( Map.of( first, "first", second, "second" ), entity.descriptions );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void nestedExcludedColumns(DomainModelScope scope) {
		final var binding = scope.getDomainModel().getEntityBinding( MyEntity.class.getName() );
		final var columns = binding.getAuxiliaryTable().getColumns().stream().map( column -> column.getName() ).toList();
		assertTrue( columns.contains( "quantity" ) );
		assertFalse( columns.contains( "note" ) );
		assertFalse( columns.contains( "attempts" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void nestedExcludedAttributes(SessionFactoryScope scope) {
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var details = log.find( MyEntity.class, 1L, revCreate ).details;
			assertNull( details.note );
			assertEquals( 3, details.measurements.quantity );
			assertEquals( 0, details.measurements.attempts );
			assertNull( log.find( MyEntity.class, 4L, revCreate ).details.measurements );
		}
		try (var session = scope.getSessionFactory().withOptions().atChangeset( revUpdate ).openSession()) {
			final var details = session.createSelectionQuery( "from MyEntity where id = 1", MyEntity.class )
					.getSingleResult().details;
			assertNull( details.note );
			assertEquals( 5, details.measurements.quantity );
			assertEquals( 0, details.measurements.attempts );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void changeNestedAttributes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var details = session.find( MyEntity.class, 2L ).details;
			details.note = "changed";
			details.measurements.attempts = 7;
		} );
		scope.inTransaction( session -> {
			final var details = session.find( MyEntity.class, 2L ).details;
			assertEquals( "changed", details.note );
			assertEquals( 7, details.measurements.attempts );
			details.measurements.quantity = 8;
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var history = log.getHistory( MyEntity.class, 2L );
			assertEquals( 2, history.size() );
			assertEquals( 8, history.get( 1 ).entity().details.measurements.quantity );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void mutationStrategyReceivesExcludedMembers(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var entity = factory.getMappingMetamodel().getEntityDescriptor( MyEntity.class );
		final var translator = factory.getQueryEngine().getHqlTranslator();
		final var excludedUpdate = (SqmUpdateStatement<?>) translator.translate(
				"update MyEntity e set e.details.measurements.attempts = 11",
				null
		);
		final var excluded = SqmMutationStrategyHelper.assignedAttributes( excludedUpdate, entity );
		assertEquals(
				List.of( "attempts" ),
				excluded.attributes().stream().map( attribute -> attribute.getAttributeName() ).toList()
		);
		assertArrayEquals(
				new int[] { entity.findAttributeMapping( "details" ).getStateArrayPosition() },
				excluded.attributeIndexes()
		);
		final var log = (MutationLog) entity.getMutationQuerySupport();
		assertEquals( MutationLog.Change.NONE, log.updateKind( entity, excluded ) );

		final var mixedUpdate = (SqmUpdateStatement<?>) translator.translate(
				"update MyEntity e set e.details.note = 'private', e.details.label = 'public'",
				null
		);
		final var mixed = SqmMutationStrategyHelper.assignedAttributes( mixedUpdate, entity );
		assertEquals(
				List.of( "note", "label" ),
				mixed.attributes().stream().map( attribute -> attribute.getAttributeName() ).toList()
		);
		assertArrayEquals( excluded.attributeIndexes(), mixed.attributeIndexes() );
		assertEquals( MutationLog.Change.UPDATE, log.updateKind( entity, mixed ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void bulkUpdateNestedAttributes(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery(
				"update MyEntity set details.measurements.attempts = 9 where id = 3"
		).executeUpdate() );
		scope.inTransaction( session -> session.createMutationQuery(
				"update MyEntity set details.label = 'new', details.note = 'hidden' where id = 3"
		).executeUpdate() );
		scope.inSession( session -> {
			final var details = session.find( MyEntity.class, 3L ).details;
			assertEquals( 9, details.measurements.attempts );
			assertEquals( "hidden", details.note );
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var history = log.getHistory( MyEntity.class, 3L );
			assertEquals( 2, history.size() );
			assertEquals( "new", history.get( 1 ).entity().details.label );
		}
	}

	private static final int revCreate = 1;
	private static final int revUpdate = 2;

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void formulaUsesAuditedColumns(SessionFactoryScope scope) {
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			var original = log.find( MyEntity.class, 1L, revCreate );
			assertEquals( "VISIBLE", original.upperName );
			assertNull( original.upperSecret );
			assertEquals( "UPDATED", log.find( MyEntity.class, 1L, revUpdate ).upperName );
		}
	}

	@Test
	@Order(0)
	void testNoCollectionAuditTableForExcludedCollection(DomainModelScope scope) {
		for ( var table : scope.getDomainModel().collectTableMappings() ) {
			assertFalse( table.getName().contains( "tags_AUD" ),
					"Excluded @ElementCollection should not have an audit table" );
		}
	}

	@Test
	@Order(1)
	void testAuditTableHasNoExcludedColumns(SessionFactoryScope scope) {
		// Read audit data via AuditLog.find (uses AuditEntityLoader / LoaderSelectBuilder)
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var entity = auditLog.find( MyEntity.class, 1L, revCreate );
			assertNotNull( entity );
			assertEquals( "visible", entity.name );
			// Excluded properties should be null/empty when loaded from audit table
			assertNull( entity.secret );
			assertNull( entity.address );
			assertNull( entity.tags );
		}
	}

	@Test
	@Order(2)
	void testExcludedPropertiesNullAfterUpdate(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var entity = auditLog.find( MyEntity.class, 1L, revUpdate );
			assertNotNull( entity );
			assertEquals( "updated", entity.name );
			assertNull( entity.secret );
			assertNull( entity.address );
			assertNull( entity.tags );
		}
	}

	@Test
	@Order(3)
	void testPointInTimeReadViaAtTransaction(SessionFactoryScope scope) {
		try (var s = scope.getSessionFactory().withOptions()
				.atChangeset( revCreate ).openSession()) {
			final var entity = s.find( MyEntity.class, 1L );
			assertNotNull( entity );
			assertEquals( "visible", entity.name );
			assertNull( entity.secret );
			assertNull( entity.address );
			assertNull( entity.tags );
		}
	}

	@Test
	@Order(4)
	void testGetHistoryWithExcludedProperties(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			final var history = auditLog.getHistory( MyEntity.class, 1L );
			assertEquals( 2, history.size() );
			assertEquals( ModificationType.ADD, history.get( 0 ).modificationType() );
			assertNull( history.get( 0 ).entity().secret );
			assertNull( history.get( 0 ).entity().address );
			assertNull( history.get( 0 ).entity().tags );
			assertEquals( ModificationType.MOD, history.get( 1 ).modificationType() );
			assertEquals( "updated", history.get( 1 ).entity().name );
			assertNull( history.get( 1 ).entity().secret );
			assertNull( history.get( 1 ).entity().tags );
		}
	}

	@Test
	@Order(5)
	void testCurrentDataStillHasExcludedProperties(SessionFactoryScope scope) {
		// Verify the current (non-audit) data still has the excluded properties
		scope.inSession( session -> {
			final var entity = session.find( MyEntity.class, 1L );
			assertNotNull( entity );
			assertEquals( "updated", entity.name );
			assertEquals( "changed-secret", entity.secret );
			assertNotNull( entity.address );
			assertEquals( "Paris", entity.address.city );
			assertEquals( 2, entity.tags.size() );
			assertTrue( entity.tags.contains( "java" ) );
		} );
	}
}
