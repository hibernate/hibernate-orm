package org.hibernate.orm.test.version.sqlserver;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.Generated;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.generator.EventType;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.BasicType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A SQL Server {@code rowversion} column mapped as a database-generated {@code @Version}.
 */
@JiraKey("HHH-14736")
@RequiresDialect(SQLServerDialect.class)
@DomainModel(annotatedClasses = SQLServerRowVersionTest.Thing.class)
@SessionFactory
public class SQLServerRowVersionTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testGeneratedOnInsertAndUpdate(SessionFactoryScope scope) {
		final BasicType<?> versionType = scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( Thing.class ).getVersionType();

		final Thing created = scope.fromTransaction( s -> {
			final Thing t = new Thing();
			t.id = 1L;
			t.name = "a";
			s.persist( t );
			return t;
		} );
		assertNotNull( created.version );
		assertEquals( 8, created.version.length );

		final byte[] inserted = created.version;
		final byte[] fromDb = scope.fromTransaction( s -> s.find( Thing.class, 1L ).version );
		assertArrayEquals( inserted, fromDb );

		// update of a managed entity
		final byte[] updated = scope.fromTransaction( s -> {
			final Thing t = s.find( Thing.class, 1L );
			t.name = "b";
			s.flush();
			return t.version;
		} );
		assertTrue( versionType.compare( inserted, updated ) < 0 );
		assertArrayEquals( updated, scope.fromTransaction( s -> s.find( Thing.class, 1L ).version ) );

		// merge of a detached entity
		created.version = updated;
		created.name = "c";
		final byte[] merged = scope.fromTransaction( s -> {
			final Thing t = s.merge( created );
			s.flush();
			return t.version;
		} );
		assertTrue( versionType.compare( updated, merged ) < 0 );
		assertArrayEquals( merged, scope.fromTransaction( s -> s.find( Thing.class, 1L ).version ) );
	}

	@Test
	void testStaleUpdateFails(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final Thing t = new Thing();
			t.id = 2L;
			t.name = "a";
			s.persist( t );
		} );

		assertThrows( OptimisticLockException.class, () -> scope.inTransaction( s1 -> {
			final Thing stale = s1.find( Thing.class, 2L );
			// a concurrent update in another transaction bumps the rowversion
			scope.inTransaction( s2 -> s2.find( Thing.class, 2L ).name = "concurrent" );
			stale.name = "stale";
			s1.flush();
		} ) );

		assertEquals( "concurrent", scope.fromTransaction( s -> s.find( Thing.class, 2L ).name ) );
	}

	@Test
	void testStaleMergeFails(SessionFactoryScope scope) {
		final Thing detached = scope.fromTransaction( s -> {
			final Thing t = new Thing();
			t.id = 3L;
			t.name = "a";
			s.persist( t );
			return t;
		} );
		scope.inTransaction( s -> s.find( Thing.class, 3L ).name = "concurrent" );

		detached.name = "stale";
		assertThrows( OptimisticLockException.class,
				() -> scope.inTransaction( s -> s.merge( detached ) ) );
	}

	//tag::domain-version-rowversion-mapping-example[]
	@Entity(name = "Thing")
	@Table(name = "rowversion_thing")
	public static class Thing {
		@Id
		Long id;

		@Version
		@Generated(event = {EventType.INSERT, EventType.UPDATE})
		@Column(columnDefinition = "rowversion")
		byte[] version;

		String name;
	}
	//end::domain-version-rowversion-mapping-example[]
}
