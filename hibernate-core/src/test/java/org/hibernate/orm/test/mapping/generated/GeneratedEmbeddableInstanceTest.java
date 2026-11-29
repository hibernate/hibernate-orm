package org.hibernate.orm.test.mapping.generated;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;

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
 * Generation of a property of a mutable embeddable must not replace the
 * instance held by the entity, so that a reference to it remains valid.
 */
@JiraKey("HHH-21306")
@DomainModel(annotatedClasses = {
		GeneratedEmbeddableInstanceTest.VmTimestampEntity.class,
		GeneratedEmbeddableInstanceTest.DbTimestampEntity.class,
		GeneratedEmbeddableInstanceTest.GeneratedEntity.class,
		GeneratedEmbeddableInstanceTest.CollectionEntity.class,
		GeneratedEmbeddableInstanceTest.VmRecordEntity.class,
		GeneratedEmbeddableInstanceTest.DbRecordEntity.class,
		GeneratedEmbeddableInstanceTest.PolymorphicVmEntity.class,
		GeneratedEmbeddableInstanceTest.PolymorphicVmAudit.class,
		GeneratedEmbeddableInstanceTest.UserVmAudit.class,
		GeneratedEmbeddableInstanceTest.PolymorphicDbEntity.class,
		GeneratedEmbeddableInstanceTest.PolymorphicDbAudit.class,
		GeneratedEmbeddableInstanceTest.UserDbAudit.class
})
@SessionFactory
class GeneratedEmbeddableInstanceTest {

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void vmTimestamp(SessionFactoryScope scope) {
		assertInstanceKept( scope, VmTimestampEntity.class, VmTimestampEntity::new, VmTimestampAudit::new );
	}

	@Test
	void dbTimestamp(SessionFactoryScope scope) {
		assertInstanceKept( scope, DbTimestampEntity.class, DbTimestampEntity::new, DbTimestampAudit::new );
	}

	@Test
	void generated(SessionFactoryScope scope) {
		assertInstanceKept( scope, GeneratedEntity.class, GeneratedEntity::new, GeneratedAudit::new );
	}

	@Test
	void polymorphicVmTimestamp(SessionFactoryScope scope) {
		assertInstanceKept( scope, PolymorphicVmEntity.class, PolymorphicVmEntity::new, UserVmAudit::new );
	}

	@Test
	void polymorphicDbTimestamp(SessionFactoryScope scope) {
		assertInstanceKept( scope, PolymorphicDbEntity.class, PolymorphicDbEntity::new, UserDbAudit::new );
	}

	@Test
	void collection(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final CollectionEntity entity = new CollectionEntity();
			final CollectionAudit audit = new CollectionAudit();
			audit.tags.add( "gavin" );
			entity.audit = audit;
			s.persist( entity );
			s.flush();
			assertThat( entity.audit ).isSameAs( audit );
			assertThat( audit.validSince ).isNotNull();
			assertThat( audit.tags ).containsExactly( "gavin" );
			audit.tags.add( "steve" );
		} );
		scope.inTransaction( s -> {
			final CollectionEntity entity = s.find( CollectionEntity.class, 1L );
			assertThat( entity.audit.tags ).containsExactly( "gavin", "steve" );
		} );
	}

	@Test
	void vmTimestampRecord(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final VmRecordEntity entity = new VmRecordEntity();
			entity.audit = new RecordAudit( null, "gavin" );
			s.persist( entity );
			s.flush();
			assertThat( entity.audit.validSince() ).isNotNull();
			entity.audit = new RecordAudit( entity.audit.validSince(), "steve" );
		} );
		scope.inTransaction( s -> {
			final VmRecordEntity entity = s.find( VmRecordEntity.class, 1L );
			assertThat( entity.audit.userName() ).isEqualTo( "steve" );
		} );
	}

	@Test
	void dbTimestampRecord(SessionFactoryScope scope) {
		scope.inTransaction( s -> {
			final DbRecordEntity entity = new DbRecordEntity();
			entity.audit = new DbRecordAudit( null, "gavin" );
			s.persist( entity );
			s.flush();
			assertThat( entity.audit.validSince() ).isNotNull();
			entity.audit = new DbRecordAudit( entity.audit.validSince(), "steve" );
		} );
		scope.inTransaction( s -> {
			final DbRecordEntity entity = s.find( DbRecordEntity.class, 1L );
			assertThat( entity.audit.userName() ).isEqualTo( "steve" );
		} );
	}

	private static <A extends Audit, E extends Audited<A>> void assertInstanceKept(
			SessionFactoryScope scope, Class<E> entityClass, Supplier<E> constructor, Supplier<A> auditConstructor) {
		// generated on insert
		scope.inTransaction( s -> {
			final E entity = constructor.get();
			final A audit = auditConstructor.get();
			audit.setUserName( "gavin" );
			entity.setAudit( audit );
			s.persist( entity );
			s.flush();
			assertThat( entity.getAudit() ).isSameAs( audit );
			assertThat( audit.generated() ).isNotNull();
			audit.setUserName( "steve" );
		} );
		// generated on update
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			final A audit = entity.getAudit();
			assertThat( audit.getUserName() ).isEqualTo( "steve" );
			audit.setUserName( "max" );
			s.flush();
			assertThat( entity.getAudit() ).isSameAs( audit );
			audit.setUserName( "emmanuel" );
		} );
		scope.inTransaction( s -> {
			final E entity = s.find( entityClass, 1L );
			assertThat( entity.getAudit().getUserName() ).isEqualTo( "emmanuel" );
		} );
	}

	interface Audit {
		String getUserName();
		void setUserName(String userName);
		Object generated();
	}

	interface Audited<A extends Audit> {
		A getAudit();
		void setAudit(A audit);
	}

	@Entity(name = "VmTimestampEntity")
	public static class VmTimestampEntity implements Audited<VmTimestampAudit> {
		@Id
		Long id = 1L;
		@Embedded
		VmTimestampAudit audit;

		@Override
		public VmTimestampAudit getAudit() {
			return audit;
		}

		@Override
		public void setAudit(VmTimestampAudit audit) {
			this.audit = audit;
		}
	}

	@Embeddable
	public static class VmTimestampAudit implements Audit {
		@CurrentTimestamp(source = SourceType.VM)
		Instant validSince;
		@Column(name = "user_name")
		String userName;

		@Override
		public String getUserName() {
			return userName;
		}

		@Override
		public void setUserName(String userName) {
			this.userName = userName;
		}

		@Override
		public Object generated() {
			return validSince;
		}
	}

	@Entity(name = "DbTimestampEntity")
	public static class DbTimestampEntity implements Audited<DbTimestampAudit> {
		@Id
		Long id = 1L;
		@Embedded
		DbTimestampAudit audit;

		@Override
		public DbTimestampAudit getAudit() {
			return audit;
		}

		@Override
		public void setAudit(DbTimestampAudit audit) {
			this.audit = audit;
		}
	}

	@Embeddable
	public static class DbTimestampAudit implements Audit {
		@CurrentTimestamp(source = SourceType.DB)
		Instant validSince;
		@Column(name = "user_name")
		String userName;

		@Override
		public String getUserName() {
			return userName;
		}

		@Override
		public void setUserName(String userName) {
			this.userName = userName;
		}

		@Override
		public Object generated() {
			return validSince;
		}
	}

	@Entity(name = "GeneratedEntity")
	public static class GeneratedEntity implements Audited<GeneratedAudit> {
		@Id
		Long id = 1L;
		@Embedded
		GeneratedAudit audit;

		@Override
		public GeneratedAudit getAudit() {
			return audit;
		}

		@Override
		public void setAudit(GeneratedAudit audit) {
			this.audit = audit;
		}
	}

	@Embeddable
	public static class GeneratedAudit implements Audit {
		@Generated(event = {EventType.INSERT, EventType.UPDATE})
		@ColumnDefault("1")
		Integer revision;
		@Column(name = "user_name")
		String userName;

		@Override
		public String getUserName() {
			return userName;
		}

		@Override
		public void setUserName(String userName) {
			this.userName = userName;
		}

		@Override
		public Object generated() {
			return revision;
		}
	}

	@Entity(name = "CollectionEntity")
	public static class CollectionEntity {
		@Id
		Long id = 1L;
		@Embedded
		CollectionAudit audit;
	}

	@Embeddable
	public static class CollectionAudit {
		@CurrentTimestamp(source = SourceType.DB)
		Instant validSince;
		@ElementCollection
		@OrderColumn
		List<String> tags = new ArrayList<>();
	}

	@Entity(name = "VmRecordEntity")
	public static class VmRecordEntity {
		@Id
		Long id = 1L;
		@Embedded
		RecordAudit audit;
	}

	@Embeddable
	public record RecordAudit(
			@CurrentTimestamp(source = SourceType.VM) Instant validSince,
			@Column(name = "user_name") String userName) {
	}

	@Entity(name = "DbRecordEntity")
	public static class DbRecordEntity {
		@Id
		Long id = 1L;
		@Embedded
		DbRecordAudit audit;
	}

	@Embeddable
	public record DbRecordAudit(
			@CurrentTimestamp(source = SourceType.DB) Instant validSince,
			@Column(name = "user_name") String userName) {
	}

	@Entity(name = "PolymorphicVmEntity")
	public static class PolymorphicVmEntity implements Audited<PolymorphicVmAudit> {
		@Id
		Long id = 1L;
		@Embedded
		PolymorphicVmAudit audit;

		@Override
		public PolymorphicVmAudit getAudit() {
			return audit;
		}

		@Override
		public void setAudit(PolymorphicVmAudit audit) {
			this.audit = audit;
		}
	}

	@Embeddable
	@DiscriminatorColumn(name = "audit_type")
	@DiscriminatorValue("audit")
	public static class PolymorphicVmAudit implements Audit {
		@CurrentTimestamp(source = SourceType.VM)
		Instant validSince;
		@Column(name = "user_name")
		String userName;

		@Override
		public String getUserName() {
			return userName;
		}

		@Override
		public void setUserName(String userName) {
			this.userName = userName;
		}

		@Override
		public Object generated() {
			return validSince;
		}
	}

	@Embeddable
	@DiscriminatorValue("user")
	public static class UserVmAudit extends PolymorphicVmAudit {
		String department = "sales";
	}

	@Entity(name = "PolymorphicDbEntity")
	public static class PolymorphicDbEntity implements Audited<PolymorphicDbAudit> {
		@Id
		Long id = 1L;
		@Embedded
		PolymorphicDbAudit audit;

		@Override
		public PolymorphicDbAudit getAudit() {
			return audit;
		}

		@Override
		public void setAudit(PolymorphicDbAudit audit) {
			this.audit = audit;
		}
	}

	@Embeddable
	@DiscriminatorColumn(name = "audit_type")
	@DiscriminatorValue("audit")
	public static class PolymorphicDbAudit implements Audit {
		@CurrentTimestamp(source = SourceType.DB)
		Instant validSince;
		@Column(name = "user_name")
		String userName;

		@Override
		public String getUserName() {
			return userName;
		}

		@Override
		public void setUserName(String userName) {
			this.userName = userName;
		}

		@Override
		public Object generated() {
			return validSince;
		}
	}

	@Embeddable
	@DiscriminatorValue("user")
	public static class UserDbAudit extends PolymorphicDbAudit {
		String department = "sales";
	}
}
