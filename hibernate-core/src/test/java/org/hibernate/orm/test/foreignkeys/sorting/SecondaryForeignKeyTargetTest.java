package org.hibernate.orm.test.foreignkeys.sorting;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Explicit secondary-key names retain their actual referenced table.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = { SecondaryForeignKeyTargetTest.Target.class, SecondaryForeignKeyTargetTest.Owner.class })
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
class SecondaryForeignKeyTargetTest {
	@Test
	void targetIsSecondaryKey(DomainModelScope scope, SessionFactoryScope factories) {
		final var metadata = scope.getDomainModel();
		final var target = metadata.getEntityBinding( Target.class.getName() );
		final var secondary = target.getJoins().get( 0 );
		final var owner = metadata.getEntityBinding( Owner.class.getName() );
		assertThat( owner.getTable().getForeignKeyCollection() ).hasSize( 1 );
		final var key = owner.getTable().getForeignKeyCollection().iterator().next();
		assertThat( key.getReferencedTable() ).isSameAs( secondary.getTable() );
		assertThat( key.getResolvedColumnMappings().mappings().get( 0 ).referencedColumn() )
				.isSameAs( secondary.getKey().getColumns().get( 0 ) );
		factories.inTransaction( session -> {
			final var entity = new Target();
			entity.id = 10L;
			entity.payload = "secondary-row";
			session.persist( entity );
			final var association = new Owner();
			association.id = 1L;
			association.target = entity;
			session.persist( association );
		} );
		factories.inTransaction( session -> {
			assertThat( session.find( Owner.class, 1L ).target.payload ).isEqualTo( "secondary-row" );
			assertThat( session.find( Target.class, 10L ).owners ).hasSize( 1 );
			session.createNativeMutationQuery( "insert into fk_secondary_root (root_id) values (11)" ).executeUpdate();
		} );
		assertThatThrownBy( () -> factories.inTransaction( session -> session.createNativeMutationQuery(
				"insert into fk_secondary_owner (id,target_ref) values (2,11)"
		).executeUpdate() ) ).isInstanceOf( ConstraintViolationException.class );
	}

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Entity(name = "SecondaryTarget")
	@Table(name = "fk_secondary_root")
	@SecondaryTable(name = "fk_secondary_details", pkJoinColumns = @PrimaryKeyJoinColumn(name = "secondary_id"))
	static class Target {
		@Id
		@Column(name = "root_id")
		Long id;
		@Column(table = "fk_secondary_details")
		String payload;
		@OneToMany(mappedBy = "target")
		List<Owner> owners;
	}

	@Entity(name = "SecondaryOwner")
	@Table(name = "fk_secondary_owner")
	static class Owner {
		@Id
		Long id;
		@ManyToOne
		@JoinColumn(name = "target_ref", referencedColumnName = "secondary_id")
		Target target;
	}
}
