package org.hibernate.orm.test.mapping.readwrite;

import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.Table;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelProducer;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DomainModel
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21464")
class NotNullDiscriminatorColumnTransformerTest implements DomainModelProducer {
	@Override
	public MetadataImplementor produceModel(StandardServiceRegistry registry) {
		final var model = (MetadataImplementor) new MetadataSources( registry )
				.addAnnotatedClass( SingleRoot.class )
				.addAnnotatedClass( SingleMapped.class )
				.addAnnotatedClass( SingleOther.class )
				.addAnnotatedClass( JoinedRoot.class )
				.addAnnotatedClass( JoinedMapped.class )
				.addAnnotatedClass( JoinedOther.class )
				.buildMetadata();
		for ( var root : new Class<?>[] {SingleRoot.class, JoinedRoot.class} ) {
			final var column = model.getEntityBinding( root.getName() ).getDiscriminator().getColumns().get( 0 );
			column.setCustomRead( "dtype - 10" );
			column.setCustomWrite( "? + 10" );
		}
		return model;
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void deleteSingleTable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new SingleMapped() );
			session.createNativeMutationQuery( "insert into single_root (id, dtype) values (2, 19)" ).executeUpdate();
		} );
		assertDelete( scope, SingleRoot.class, SingleOther.class );
	}

	@Test
	void deleteJoined(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new JoinedMapped() );
			session.createNativeMutationQuery( "insert into joined_root (id, dtype) values (2, 19)" ).executeUpdate();
			session.createNativeMutationQuery( "insert into joined_other (id) values (2)" ).executeUpdate();
		} );
		assertDelete( scope, JoinedRoot.class, JoinedOther.class );
	}

	private static <R> void assertDelete(SessionFactoryScope scope, Class<R> root, Class<? extends R> other) {
		assertThatThrownBy( () -> scope.inTransaction(
				session -> session.remove( session.getReference( other, 1L ) )
		) ).isInstanceOf( OptimisticLockException.class );
		scope.inTransaction( session -> {
			assertThat( session.find( root, 1L ) ).isNotNull();
			session.remove( session.getReference( other, 2L ) );
		} );
		scope.inTransaction( session -> assertThat( session.find( root, 2L ) ).isNull() );
	}

	@Entity(name = "SingleRoot")
	@Inheritance
	@Table(name = "single_root")
	@DiscriminatorColumn(name = "dtype", discriminatorType = DiscriminatorType.INTEGER)
	@DiscriminatorValue("1")
	static class SingleRoot {
		@Id
		Long id = 1L;
	}

	@Entity(name = "SingleMapped")
	@DiscriminatorValue("2")
	static class SingleMapped extends SingleRoot {
	}

	@Entity(name = "SingleOther")
	@DiscriminatorValue("not null")
	static class SingleOther extends SingleRoot {
	}

	@Entity(name = "JoinedRoot")
	@Inheritance(strategy = InheritanceType.JOINED)
	@Table(name = "joined_root")
	@DiscriminatorColumn(name = "dtype", discriminatorType = DiscriminatorType.INTEGER)
	@DiscriminatorValue("1")
	static class JoinedRoot {
		@Id
		Long id = 1L;
	}

	@Entity(name = "JoinedMapped")
	@Table(name = "joined_mapped")
	@DiscriminatorValue("2")
	static class JoinedMapped extends JoinedRoot {
	}

	@Entity(name = "JoinedOther")
	@Table(name = "joined_other")
	@DiscriminatorValue("not null")
	static class JoinedOther extends JoinedRoot {
	}
}
