package org.hibernate.orm.test.collection.idbag;

import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.generator.GeneratorCreationContext;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SessionFactory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the graph-based {@code ActionQueue}.
 *
 * @author Steve Ebersole
 */
public class IdBagAddAndRemoveTest extends AbstractIdBagAddAndRemoveTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@DomainModel(annotatedClasses = ScopedOwner.class)
	@SessionFactory
	void collectionIdentifierCompletesItsPreparedGeneratorOnce(SessionFactoryScope scope) {
		final var collection = scope.getMetadataImplementor().getCollectionBindings().stream()
				.filter( binding -> binding.getOwner().getMappedClass() == ScopedOwner.class )
				.findFirst().orElseThrow();
		final var generator = ScopedIdBagGenerator.last;
		assertThat( generator ).isNotNull();
		assertThat( generator.configurations ).isEqualTo( 1 );
		assertThat( generator.registrations ).isEqualTo( 1 );
		assertThat( generator.initializations ).isEqualTo( 0 );
		final var owner = new ScopedOwner();
		owner.values.add( "first" );
		owner.values.add( "second" );
		scope.inTransaction( session -> session.persist( owner ) );
		assertThat( scope.getSessionFactory().getMappingMetamodel().getCollectionDescriptor( collection.getRole() ).getGenerator() )
				.isSameAs( generator );
		assertThat( generator.configurations ).isEqualTo( 1 );
		assertThat( generator.registrations ).isEqualTo( 1 );
		assertThat( generator.initializations ).isEqualTo( 1 );
		scope.inTransaction( session -> {
			assertThat( session.find( ScopedOwner.class, 1L ).values ).containsExactlyInAnyOrder( "first", "second" );
			assertThat( session.createNativeQuery( "select row_id from scoped_idbag_values", Long.class ).getResultList() )
					.hasSize( 2 ).doesNotContainNull().doesNotHaveDuplicates();
		} );
	}

	@Entity(name = "ScopedIdBagOwner")
	@Table(name = "scoped_idbag_owner")
	static class ScopedOwner {
		@Id Long id = 1L;
		@ElementCollection
		@CollectionTable(name = "scoped_idbag_values", joinColumns = @JoinColumn(name = "owner_id"))
		@Column(name = "bag_value")
		@CollectionId(column = @Column(name = "row_id"), generatorImplementation = ScopedIdBagGenerator.class)
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<String> values = new ArrayList<>();
	}

	public static class ScopedIdBagGenerator extends SequenceStyleGenerator {
		private static ScopedIdBagGenerator last;
		private int configurations;
		private int registrations;
		private int initializations;

		public ScopedIdBagGenerator() {
			last = this;
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			configurations++;
			parameters.setProperty( SEQUENCE_PARAM, "scoped_idbag_seq" );
			super.configure( context, parameters );
		}

		@Override
		public void registerExportables(Database database) {
			registrations++;
			super.registerExportables( database );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			initializations++;
			super.initialize( context );
		}
	}
}
