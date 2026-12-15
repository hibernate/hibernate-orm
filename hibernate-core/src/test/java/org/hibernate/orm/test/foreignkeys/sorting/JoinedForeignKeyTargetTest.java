package org.hibernate.orm.test.foreignkeys.sorting;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Table;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.binders.ForeignKeyResolution;
import org.hibernate.boot.mapping.internal.binders.SelectableCorrespondence;
import org.hibernate.boot.mapping.internal.binders.SelectableOrderResolution;
import org.hibernate.boot.mapping.internal.materialize.ForeignKeyMappingMaterializer;
import org.hibernate.boot.mapping.internal.materialize.ResolvedForeignKey;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// A subclass's unique column is distinct from an equally named ancestor ID.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = {
		JoinedForeignKeyTargetTest.Root.class,
		JoinedForeignKeyTargetTest.Child.class,
		JoinedForeignKeyTargetTest.Owner.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
class JoinedForeignKeyTargetTest {
	@Test
	void retainsExplicitUniqueTarget(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var child = metadata.getEntityBinding( Child.class.getName() );
		final var owner = metadata.getEntityBinding( Owner.class.getName() );
		final var target = child.getProperty( "alternate" ).getColumns().get( 0 );
		final var association = (org.hibernate.mapping.ManyToOne) owner.getProperty( "reference" ).getValue();
		assertThat( association.isReferenceToPrimaryKey() ).isFalse();
		assertThat( association.getReferencedPropertyName() ).isEqualTo( "alternate" );
		final var key = owner.getTable().getForeignKeyCollection().stream()
				.filter( foreignKey -> foreignKey.getColumns().get( 0 ).getName().equals( "local_ref" ) )
				.findFirst().orElseThrow();
		assertThat( key.getReferencedTable() ).isSameAs( child.getTable() );
		assertThat( key.isReferenceToPrimaryKey() ).isFalse();
		assertThat( key.getResolvedColumnMappings().mappings().get( 0 ).referencedColumn() ).isSameAs( target );
		metadata.orderColumns( false );
		metadata.orderColumns( false );
		assertThat( key.getResolvedColumnMappings().mappings().get( 0 ).referencedColumn() ).isSameAs( target );
	}

	@Test
	void strictMaterializationPreservesCanonicalTarget(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var child = metadata.getEntityBinding( Child.class.getName() );
		final var owner = metadata.getEntityBinding( Owner.class.getName() );
		final var local = owner.getProperty( "reference" ).getColumns().get( 0 );
		final var target = child.getProperty( "alternate" ).getColumns().get( 0 );
		final var resolved = new ResolvedForeignKey(
				owner.getTable(),
				"FK_direct_unique_target",
				child.getEntityName(),
				null,
				null,
				null,
				new SelectableOrderResolution( List.of( new SelectableCorrespondence( local, target, 0, 0, "Owner.reference" ) ) ),
				child.getTable()
		);
		assertThat( ForeignKeyMappingMaterializer.materializeForeignKey( resolved, child )
				.getResolvedColumnMappings().mappings().get( 0 ).referencedColumn() ).isSameAs( target );
		final var impostor = target.clone();
		assertThatThrownBy( () -> ForeignKeyMappingMaterializer.materializeForeignKey(
				new ResolvedForeignKey(
						owner.getTable(),
						"FK_noncanonical_target",
						child.getEntityName(),
						null,
						null,
						null,
						new SelectableOrderResolution( List.of( new SelectableCorrespondence( local, impostor, 0, 0, "Owner.reference" ) ) ),
						child.getTable()
				),
				child
		) ).isInstanceOf( MappingException.class ).hasMessageContaining( "shared_name" );

		final var identifierReference = (org.hibernate.mapping.ManyToOne) owner.getProperty( "identifierReference" ).getValue();
		final var identifierAlias = child.getIdentifier().getColumns().get( 0 ).clone();
		final var identifierRequest = ForeignKeyResolution.identifier(
				identifierReference,
				child.getEntityName(),
				new SelectableOrderResolution( List.of( new SelectableCorrespondence(
						identifierReference.getColumns().get( 0 ),
						identifierAlias,
						0,
						0,
						"Owner.identifierReference"
				) ) )
		);
		assertThat( identifierRequest.resolve( child ).selectableOrder().correspondences().get( 0 ).referencedColumn() )
				.isSameAs( child.getKey().getColumns().get( 0 ) );
	}

	@Test
	void rejectsDuplicateCanonicalTargets(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var child = metadata.getEntityBinding( Child.class.getName() );
		final var owner = metadata.getEntityBinding( Owner.class.getName() );
		final var first = owner.getProperty( "reference" ).getColumns().get( 0 );
		final var second = owner.getProperty( "identifierReference" ).getColumns().get( 0 );
		final var target = child.getKey().getColumns().get( 0 );
		final var pairs = new SelectableOrderResolution( List.of(
				new SelectableCorrespondence( first, target, 0, 0, "Owner.duplicate" ),
				new SelectableCorrespondence( second, target, 1, 0, "Owner.duplicate" )
		) );
		assertThatThrownBy( () -> ForeignKeyMappingMaterializer.materializeForeignKey(
				new ResolvedForeignKey(
						owner.getTable(),
						"FK_duplicate_target",
						child.getEntityName(),
						null,
						null,
						null,
						pairs,
						child.getTable()
				),
				child
		) ).isInstanceOf( MappingException.class ).hasMessageContaining( "Duplicate" ).hasMessageContaining( "Owner.duplicate" );
	}

	@Test
	void writesAndLoadsByUniqueValue(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var child = new Child();
			child.id = 10L;
			child.alternate = 91L;
			session.persist( child );
			final var owner = new Owner();
			owner.id = 1L;
			owner.reference = child;
			owner.identifierReference = child;
			session.persist( owner );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery( "select local_ref from fk_target_owner where id=1", Long.class ).getSingleResult() )
					.isEqualTo( 91L );
			final var owner = session.find( Owner.class, 1L );
			assertThat( owner.reference.id ).isEqualTo( 10L );
			assertThat( owner.reference.alternate ).isEqualTo( 91L );
			assertThat( owner.identifierReference.id ).isEqualTo( 10L );
			assertThat( session.createQuery( "select o.reference.alternate from TargetOwner o", Long.class ).getSingleResult() )
					.isEqualTo( 91L );
			session.createNativeMutationQuery( "insert into fk_target_owner (id,local_ref,id_ref) values (2,91,10)" ).executeUpdate();
		} );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createNativeMutationQuery(
				"insert into fk_target_owner (id,local_ref,id_ref) values (3,10,10)"
		).executeUpdate() ) ).isInstanceOf( org.hibernate.exception.ConstraintViolationException.class );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Entity(name = "TargetRoot")
	@Table(name = "fk_target_root")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Root {
		@Id
		@Column(name = "shared_name")
		Long id;
	}

	@Entity(name = "TargetChild")
	@Table(name = "fk_target_child")
	@PrimaryKeyJoinColumn(name = "child_id")
	static class Child extends Root {
		@Column(name = "shared_name", unique = true, nullable = false)
		Long alternate;
	}

	@Entity(name = "TargetOwner")
	@Table(name = "fk_target_owner")
	static class Owner {
		@Id
		Long id;
		@ManyToOne
		@JoinColumn(name = "local_ref", referencedColumnName = "shared_name")
		Child reference;
		@ManyToOne
		@JoinColumn(name = "id_ref")
		Child identifierReference;
	}
}
