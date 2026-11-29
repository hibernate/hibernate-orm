package org.hibernate.orm.test.mapping.generated;

import java.time.Instant;
import java.util.Date;
import java.util.function.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CurrentTimestamp;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.SourceType;
import org.hibernate.generator.EventType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A change to an embeddable with a generated property, made after the
 * entity was flushed, must be detected by dirty checking and written.
 */
@JiraKey("HHH-21302")
@DomainModel(annotatedClasses = {
		GeneratedEmbeddableChangeAfterFlushTest.DbTimestampEntity.class,
		GeneratedEmbeddableChangeAfterFlushTest.VmTimestampEntity.class,
		GeneratedEmbeddableChangeAfterFlushTest.InsertTimestampEntity.class,
		GeneratedEmbeddableChangeAfterFlushTest.InsertGeneratedEntity.class,
		GeneratedEmbeddableChangeAfterFlushTest.InsertUpdateGeneratedEntity.class
})
@SessionFactory
class GeneratedEmbeddableChangeAfterFlushTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void dbTimestamp(SessionFactoryScope scope) {
		assertChangesAfterFlushWritten( scope, DbTimestampEntity.class, DbTimestampEntity::new );
	}

	@Test
	void vmTimestamp(SessionFactoryScope scope) {
		assertChangesAfterFlushWritten( scope, VmTimestampEntity.class, VmTimestampEntity::new );
	}

	@Test
	void insertTimestamp(SessionFactoryScope scope) {
		assertChangesAfterFlushWritten( scope, InsertTimestampEntity.class, InsertTimestampEntity::new );
	}

	@Test
	void insertGenerated(SessionFactoryScope scope) {
		assertChangesAfterFlushWritten( scope, InsertGeneratedEntity.class, InsertGeneratedEntity::new );
	}

	@Test
	void insertUpdateGenerated(SessionFactoryScope scope) {
		assertChangesAfterFlushWritten( scope, InsertUpdateGeneratedEntity.class, InsertUpdateGeneratedEntity::new );
	}

	private static <E extends Audited> void assertChangesAfterFlushWritten(
			SessionFactoryScope scope, Class<E> entityClass, Supplier<E> constructor) {
		// change after the flush of the insert
		scope.inTransaction( s -> {
			final E entity = constructor.get();
			entity.userName( "gavin" );
			s.persist( entity );
			s.flush();
			entity.userName( "steve" );
		} );
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.userName() ).isEqualTo( "steve" );
			// change after the flush of an update
			entity.userName( "max" );
			s.flush();
			entity.userName( "emmanuel" );
		} );
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.userName() ).isEqualTo( "emmanuel" );
		} );
	}

	interface Audited {
		String userName();
		void userName(String userName);
	}

	@Entity(name = "DbTimestampEntity")
	public static class DbTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		DbTimestampAudit audit = new DbTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}
	}

	@Embeddable
	public static class DbTimestampAudit {
		@CurrentTimestamp(source = SourceType.DB)
		Date validSince;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "VmTimestampEntity")
	public static class VmTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		VmTimestampAudit audit = new VmTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}
	}

	@Embeddable
	public static class VmTimestampAudit {
		@CurrentTimestamp(source = SourceType.VM)
		Date validSince;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "InsertTimestampEntity")
	public static class InsertTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		InsertTimestampAudit audit = new InsertTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}
	}

	@Embeddable
	public static class InsertTimestampAudit {
		@CurrentTimestamp(event = EventType.INSERT)
		Instant validSince;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "InsertGeneratedEntity")
	public static class InsertGeneratedEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		InsertGeneratedAudit audit = new InsertGeneratedAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}
	}

	@Embeddable
	public static class InsertGeneratedAudit {
		@Generated(event = EventType.INSERT)
		@ColumnDefault("1")
		Integer revision;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "InsertUpdateGeneratedEntity")
	public static class InsertUpdateGeneratedEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		InsertUpdateGeneratedAudit audit = new InsertUpdateGeneratedAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}
	}

	@Embeddable
	public static class InsertUpdateGeneratedAudit {
		@Generated(event = {EventType.INSERT, EventType.UPDATE})
		@ColumnDefault("1")
		Integer revision;
		@Column(name = "user_name")
		String userName;
	}
}
