package org.hibernate.temporal.audit.collection;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;

import org.hibernate.AnnotationException;
import org.hibernate.annotations.Audited;
import org.hibernate.boot.MetadataSources;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The history of a {@code @OneToMany} which does not write its foreign key is read
 * from the audit log of the child, which must include the foreign key.
 */
@ServiceRegistry
@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
class AuditOneToManyForeignKeyValidationTest {
	@Test
	void mappedByExcludedAttributeFails(ServiceRegistryScope scope) {
		assertInvalid( scope, MappedByOwner.class, MappedByChild.class );
	}

	@Test
	void readOnlyJoinColumnOfExcludedAttributeFails(ServiceRegistryScope scope) {
		assertInvalid( scope, ReadOnlyOwner.class, ReadOnlyChild.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void nestedExcludedForeignKeyFails(ServiceRegistryScope scope) {
		assertInvalid( scope, NestedOwner.class, NestedChild.class );
	}

	@Test
	void readOnlyJoinColumnNotMappedByChildFails(ServiceRegistryScope scope) {
		assertInvalid( scope, UnmappedOwner.class, UnmappedChild.class );
	}

	@Test
	void attributeExcludedByJoinedSuperclassFails(ServiceRegistryScope scope) {
		assertInvalid( scope, JoinedOwner.class, JoinedChild.class, JoinedBase.class );
	}

	@Test
	void excludedCollectionIsValid(ServiceRegistryScope scope) {
		assertValid( scope, ExcludedOwner.class, ExcludedChild.class );
	}

	@Test
	void unauditedChildIsValid(ServiceRegistryScope scope) {
		assertValid( scope, UnauditedChildOwner.class, UnauditedChild.class );
	}

	@Test
	void auditedTablePerClassForeignKeyIsValid(ServiceRegistryScope scope) {
		assertValid( scope, UnionOwner.class, UnionChild.class, UnionBase.class );
	}

	@Test
	void auditedJoinedForeignKeyIsValid(ServiceRegistryScope scope) {
		assertValid( scope, AuditedJoinedOwner.class, AuditedJoinedChild.class, AuditedJoinedBase.class );
	}

	private static void assertInvalid(ServiceRegistryScope scope, Class<?> owner, Class<?> child, Class<?>... others) {
		final var sources = sources( scope, owner, child, others );
		final var exception = assertThrows( AnnotationException.class, sources::buildMetadata );
		assertThat( exception )
				.hasMessageContaining( "'" + owner.getName() + ".children'" )
				.hasMessageContaining( "'owner_id'" )
				.hasMessageContaining( "'" + child.getName() + "'" );
	}

	private static void assertValid(ServiceRegistryScope scope, Class<?> owner, Class<?> child, Class<?>... others) {
		final var metadata = sources( scope, owner, child, others ).buildMetadata();
		assertThat( metadata.getCollectionBinding( owner.getName() + ".children" ) ).isNotNull();
	}

	private static MetadataSources sources(
			ServiceRegistryScope scope, Class<?> owner, Class<?> child, Class<?>... others) {
		return new MetadataSources( scope.getRegistry() )
				.addAnnotatedClasses( owner, child )
				.addAnnotatedClasses( others );
	}

	@Audited
	@Entity(name = "MappedByOwner")
	static class MappedByOwner {
		@Id
		long id;
		@OneToMany(mappedBy = "owner")
		Set<MappedByChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "MappedByChild")
	static class MappedByChild {
		@Id
		long id;
		@Audited.Excluded
		@ManyToOne
		@JoinColumn(name = "owner_id")
		MappedByOwner owner;
	}

	@Audited
	@Entity(name = "NestedOwner")
	static class NestedOwner {
		@Id
		long id;
		@OneToMany(mappedBy = "link.owner")
		Set<NestedChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "NestedChild")
	static class NestedChild {
		@Id
		long id;
		@Embedded
		Link link;
	}

	@Embeddable
	static class Link {
		String label;
		@Audited.Excluded
		@ManyToOne
		@JoinColumn(name = "owner_id")
		NestedOwner owner;
	}

	@Audited
	@Entity(name = "ReadOnlyOwner")
	static class ReadOnlyOwner {
		@Id
		long id;
		@OneToMany
		@JoinColumn(name = "owner_id", insertable = false, updatable = false)
		Set<ReadOnlyChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "ReadOnlyChild")
	static class ReadOnlyChild {
		@Id
		long id;
		@Audited.Excluded
		@ManyToOne
		@JoinColumn(name = "owner_id")
		ReadOnlyOwner owner;
	}

	@Audited
	@Entity(name = "UnmappedOwner")
	static class UnmappedOwner {
		@Id
		long id;
		@OneToMany
		@JoinColumn(name = "owner_id", insertable = false, updatable = false)
		Set<UnmappedChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "UnmappedChild")
	static class UnmappedChild {
		@Id
		long id;
	}

	@Audited
	@Entity(name = "JoinedOwner")
	static class JoinedOwner {
		@Id
		long id;
		@OneToMany(mappedBy = "owner")
		Set<JoinedChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "JoinedBase")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class JoinedBase {
		@Id
		long id;
		@Audited.Excluded
		@ManyToOne
		@JoinColumn(name = "owner_id")
		JoinedOwner owner;
	}

	@Entity(name = "JoinedChild")
	static class JoinedChild extends JoinedBase {
		String name;
	}

	@Audited
	@Entity(name = "ExcludedOwner")
	static class ExcludedOwner {
		@Id
		long id;
		@Audited.Excluded
		@OneToMany(mappedBy = "owner")
		Set<ExcludedChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "ExcludedChild")
	static class ExcludedChild {
		@Id
		long id;
		@Audited.Excluded
		@ManyToOne
		@JoinColumn(name = "owner_id")
		ExcludedOwner owner;
	}

	@Audited
	@Entity(name = "UnauditedChildOwner")
	static class UnauditedChildOwner {
		@Id
		long id;
		@OneToMany(mappedBy = "owner")
		Set<UnauditedChild> children = new HashSet<>();
	}

	@Entity(name = "UnauditedChild")
	static class UnauditedChild {
		@Id
		long id;
		@ManyToOne
		@JoinColumn(name = "owner_id")
		UnauditedChildOwner owner;
	}

	@Audited
	@Entity(name = "UnionOwner")
	static class UnionOwner {
		@Id
		long id;
		@OneToMany(mappedBy = "owner")
		Set<UnionChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "UnionBase")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class UnionBase {
		@Id
		long id;
		@ManyToOne
		@JoinColumn(name = "owner_id")
		UnionOwner owner;
	}

	@Entity(name = "UnionChild")
	static class UnionChild extends UnionBase {
		String name;
	}

	@Audited
	@Entity(name = "AuditedJoinedOwner")
	static class AuditedJoinedOwner {
		@Id
		long id;
		@OneToMany(mappedBy = "owner")
		Set<AuditedJoinedChild> children = new HashSet<>();
	}

	@Audited
	@Entity(name = "AuditedJoinedBase")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class AuditedJoinedBase {
		@Id
		long id;
		@ManyToOne
		@JoinColumn(name = "owner_id")
		AuditedJoinedOwner owner;
	}

	@Entity(name = "AuditedJoinedChild")
	static class AuditedJoinedChild extends AuditedJoinedBase {
		String name;
	}
}
