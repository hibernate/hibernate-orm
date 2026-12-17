package org.hibernate.orm.test.mapping.generated;

import java.time.Instant;
import java.util.function.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.CurrentTimestamp;
import org.hibernate.annotations.SourceType;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.generator.EventType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An embeddable with a property generated only on insert must still
 * be updatable: a change to its other properties must be written,
 * and, as for a property of an entity, the generated value must not
 * be overwritten, even by a merge or a stateless update of an instance
 * which doesn't hold it.
 */
@JiraKey("HHH-21305")
@DomainModel(annotatedClasses = {
		InsertGeneratedEmbeddableUpdateTest.CreationTimestampEntity.class,
		InsertGeneratedEmbeddableUpdateTest.DbInsertTimestampEntity.class,
		InsertGeneratedEmbeddableUpdateTest.VmInsertTimestampEntity.class,
		InsertGeneratedEmbeddableUpdateTest.CreationUpdateTimestampEntity.class,
		InsertGeneratedEmbeddableUpdateTest.MixedTimingEntity.class
})
@SessionFactory
class InsertGeneratedEmbeddableUpdateTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void creationTimestamp(SessionFactoryScope scope) {
		assertUpdateWritten( scope, CreationTimestampEntity.class, CreationTimestampEntity::new );
	}

	@Test
	void dbInsertTimestamp(SessionFactoryScope scope) {
		assertUpdateWritten( scope, DbInsertTimestampEntity.class, DbInsertTimestampEntity::new );
	}

	@Test
	void vmInsertTimestamp(SessionFactoryScope scope) {
		assertUpdateWritten( scope, VmInsertTimestampEntity.class, VmInsertTimestampEntity::new );
	}

	@Test
	void creationUpdateTimestamp(SessionFactoryScope scope) {
		assertUpdateWritten( scope, CreationUpdateTimestampEntity.class, CreationUpdateTimestampEntity::new );
	}

	@Test
	void mixedTiming(SessionFactoryScope scope) {
		assertUpdateWritten( scope, MixedTimingEntity.class, MixedTimingEntity::new );
	}

	@Test
	void mixedTimingNotOverwritten(SessionFactoryScope scope) {
		assertGeneratedValueKept( scope, MixedTimingEntity.class, MixedTimingEntity::new );
	}

	@Test
	void creationTimestampNotOverwritten(SessionFactoryScope scope) {
		assertGeneratedValueKept( scope, CreationTimestampEntity.class, CreationTimestampEntity::new );
	}

	@Test
	void dbInsertTimestampNotOverwritten(SessionFactoryScope scope) {
		assertGeneratedValueKept( scope, DbInsertTimestampEntity.class, DbInsertTimestampEntity::new );
	}

	@Test
	void vmInsertTimestampNotOverwritten(SessionFactoryScope scope) {
		assertGeneratedValueKept( scope, VmInsertTimestampEntity.class, VmInsertTimestampEntity::new );
	}

	@Test
	void creationUpdateTimestampNotOverwritten(SessionFactoryScope scope) {
		assertGeneratedValueKept( scope, CreationUpdateTimestampEntity.class, CreationUpdateTimestampEntity::new );
	}

	private static <E extends Audited> void assertUpdateWritten(
			SessionFactoryScope scope, Class<E> entityClass, Supplier<E> constructor) {
		scope.inTransaction( s -> {
			final E entity = constructor.get();
			entity.userName( "gavin" );
			s.persist( entity );
		} );
		final Instant generated = scope.fromTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.generated() ).isNotNull();
			entity.userName( "steve" );
			return entity.generated();
		} );
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.userName() ).isEqualTo( "steve" );
			assertThat( entity.generated() ).isEqualTo( generated );
		} );
	}

	private static <E extends Audited> void assertGeneratedValueKept(
			SessionFactoryScope scope, Class<E> entityClass, Supplier<E> constructor) {
		scope.inTransaction( s -> {
			final E entity = constructor.get();
			entity.userName( "gavin" );
			s.persist( entity );
		} );
		final Instant generated = scope.fromTransaction( s -> s.find( entityClass, 1L ).generated() );
		assertThat( generated ).isNotNull();
		// a detached instance which doesn't hold the generated value
		scope.inTransaction( s -> {
			final E detached = constructor.get();
			detached.userName( "steve" );
			s.merge( detached );
		} );
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.userName() ).isEqualTo( "steve" );
			assertThat( entity.generated() ).isEqualTo( generated );
		} );
		scope.inStatelessTransaction( s -> {
			final E detached = constructor.get();
			detached.userName( "max" );
			s.update( detached );
		} );
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.userName() ).isEqualTo( "max" );
			assertThat( entity.generated() ).isEqualTo( generated );
		} );
	}

	interface Audited {
		String userName();
		void userName(String userName);
		Instant generated();
	}

	@Entity(name = "CreationTimestampEntity")
	public static class CreationTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		CreationTimestampAudit audit = new CreationTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}

		@Override
		public Instant generated() {
			return audit.created;
		}
	}

	@Embeddable
	public static class CreationTimestampAudit {
		@CreationTimestamp
		Instant created;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "DbInsertTimestampEntity")
	public static class DbInsertTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		DbInsertTimestampAudit audit = new DbInsertTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}

		@Override
		public Instant generated() {
			return audit.validSince;
		}
	}

	@Embeddable
	public static class DbInsertTimestampAudit {
		@CurrentTimestamp(event = EventType.INSERT, source = SourceType.DB)
		Instant validSince;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "VmInsertTimestampEntity")
	public static class VmInsertTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		VmInsertTimestampAudit audit = new VmInsertTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}

		@Override
		public Instant generated() {
			return audit.validSince;
		}
	}

	@Embeddable
	public static class VmInsertTimestampAudit {
		@CurrentTimestamp(event = EventType.INSERT, source = SourceType.VM)
		Instant validSince;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "CreationUpdateTimestampEntity")
	public static class CreationUpdateTimestampEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		CreationUpdateTimestampAudit audit = new CreationUpdateTimestampAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}

		@Override
		public Instant generated() {
			return audit.created;
		}
	}

	@Embeddable
	public static class CreationUpdateTimestampAudit {
		@CreationTimestamp
		Instant created;
		@UpdateTimestamp
		Instant updated;
		@Column(name = "user_name")
		String userName;
	}

	@Entity(name = "MixedTimingEntity")
	public static class MixedTimingEntity implements Audited {
		@Id
		Long id = 1L;
		@Embedded
		MixedTimingAudit audit = new MixedTimingAudit();

		@Override
		public String userName() {
			return audit.userName;
		}

		@Override
		public void userName(String userName) {
			audit.userName = userName;
		}

		@Override
		public Instant generated() {
			return audit.created;
		}
	}

	@Embeddable
	public static class MixedTimingAudit {
		@CreationTimestamp
		Instant created;
		@UpdateTimestamp(source = SourceType.DB)
		Instant updated;
		@Column(name = "user_name")
		String userName;
	}
}
