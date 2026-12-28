package org.hibernate.orm.test.bootstrap.binding.annotations.override;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The foreign keys of a join table given in an {@link AssociationOverride} are applied.
 */
@ServiceRegistry
@JiraKey("HHH-13398")
class JoinTableAssociationOverrideForeignKeyTest {
	@Test
	void foreignKeysOfOverriddenJoinTable(ServiceRegistryScope scope) {
		var metadata = buildMetadata( scope, FirstOwner.class, SecondOwner.class );
		assertThat( foreignKeys( metadata, "first_links" ) ).isEqualTo( Map.of(
				"fk_first_owner", FirstOwner.class.getName(),
				"fk_first_target", Target.class.getName() ) );
		assertThat( foreignKeys( metadata, "second_links" ) ).isEqualTo( Map.of(
				"fk_second_owner", SecondOwner.class.getName(),
				"fk_second_target", Target.class.getName() ) );
	}

	@Test
	void foreignKeysOfOverriddenJoinColumns(ServiceRegistryScope scope) {
		var metadata = buildMetadata( scope, JoinColumnOwner.class );
		assertThat( foreignKeys( metadata, "column_links" ).keySet() )
				.isEqualTo( Set.of( "fk_column_owner", "fk_column_target" ) );
	}

	@Test
	void foreignKeyOfAssociationOverride(ServiceRegistryScope scope) {
		// the workaround before HHH-13398: only the key foreign key could be named
		var metadata = buildMetadata( scope, OverrideForeignKeyOwner.class );
		assertThat( foreignKeys( metadata, "override_links" ) )
				.containsEntry( "fk_override_owner", OverrideForeignKeyOwner.class.getName() );
	}

	@Test
	void foreignKeysOfInheritedJoinTable(ServiceRegistryScope scope) {
		var metadata = buildMetadata( scope, InheritingOwner.class );
		assertThat( foreignKeys( metadata, "inherited_links" ).keySet() )
				.isEqualTo( Set.of( "fk_inherited_owner", "fk_inherited_target" ) );
	}

	private static Metadata buildMetadata(ServiceRegistryScope scope, Class<?>... owners) {
		var sources = new MetadataSources( scope.getRegistry() ).addAnnotatedClass( Target.class );
		for ( var owner : owners ) {
			sources.addAnnotatedClass( owner );
		}
		return sources.buildMetadata();
	}

	private static Map<String, String> foreignKeys(Metadata metadata, String tableName) {
		var table = metadata.collectTableMappings().stream()
				.filter( t -> t.getName().equals( tableName ) )
				.findFirst()
				.orElseThrow();
		return table.getForeignKeyCollection().stream()
				.collect( Collectors.toMap( fk -> fk.getName(), fk -> fk.getReferencedEntityName() ) );
	}

	@Entity(name = "Target")
	static class Target {
		@Id long id;
	}

	@MappedSuperclass
	static class Base {
		@Id long id;
		@ManyToMany Set<Target> links;
	}

	@Entity(name = "FirstOwner")
	@AssociationOverride(name = "links", joinTable = @JoinTable(name = "first_links",
			foreignKey = @ForeignKey(name = "fk_first_owner"),
			inverseForeignKey = @ForeignKey(name = "fk_first_target")))
	static class FirstOwner extends Base {}

	@Entity(name = "SecondOwner")
	@AssociationOverride(name = "links", joinTable = @JoinTable(name = "second_links",
			foreignKey = @ForeignKey(name = "fk_second_owner"),
			inverseForeignKey = @ForeignKey(name = "fk_second_target")))
	static class SecondOwner extends Base {}

	@Entity(name = "JoinColumnOwner")
	@AssociationOverride(name = "links", joinTable = @JoinTable(name = "column_links",
			joinColumns = @JoinColumn(name = "owner_id", foreignKey = @ForeignKey(name = "fk_column_owner")),
			inverseJoinColumns = @JoinColumn(name = "target_id", foreignKey = @ForeignKey(name = "fk_column_target"))))
	static class JoinColumnOwner extends Base {}

	@Entity(name = "OverrideForeignKeyOwner")
	@AssociationOverride(name = "links", joinTable = @JoinTable(name = "override_links"),
			foreignKey = @ForeignKey(name = "fk_override_owner"))
	static class OverrideForeignKeyOwner extends Base {}

	@MappedSuperclass
	static class JoinTableBase {
		@Id long id;
		@ManyToMany
		@JoinTable(name = "inherited_links",
				foreignKey = @ForeignKey(name = "fk_inherited_owner"),
				inverseForeignKey = @ForeignKey(name = "fk_inherited_target"))
		Set<Target> links;
	}

	@Entity(name = "InheritingOwner")
	static class InheritingOwner extends JoinTableBase {}
}
