package org.hibernate.orm.test.entitygraph;

import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.FetchMethod;
import org.hibernate.boot.model.TypeContributions;
import org.hibernate.boot.model.TypeContributor;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicExtractor;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A value of a nested row is extracted by the {@link ValueExtractor} of its JDBC type,
 * even when the type is contributed and replaces a standard one.
 */
@DomainModel(
		annotatedClasses = EntityGraphNestedFetchContributedTypeTest.Owner.class,
		typeContributors = EntityGraphNestedFetchContributedTypeTest.PrefixTypeContributor.class
)
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedCollectionFetch.class)
class EntityGraphNestedFetchContributedTypeTest {
	private static final String PREFIX = "prefix:";

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@ParameterizedTest
	@EnumSource(value = FetchMethod.class, names = {"BY_ID", "NESTED"})
	void contributedExtractorIsUsed(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var owner = new Owner();
			owner.id = 1L;
			owner.labels.add( PREFIX + "hello" );
			session.persist( owner );
		} );
		scope.getCollectingStatementInspector().clear();
		scope.inTransaction( session -> {
			final var graph = session.createEntityGraph( Owner.class );
			graph.addAttributeNode( "labels" ).addOption( method );
			final var owner = session.find( graph, 1L );
			assertThat( scope.getCollectingStatementInspector().getSqlQueries().stream()
					.anyMatch( sql -> sql.contains( "json" ) ) )
					.isEqualTo( method == FetchMethod.NESTED );
			assertThat( owner.labels ).containsExactly( "hello" );
		} );
	}

	@Entity(name = "NCTOwner")
	static class Owner {
		@Id
		Long id;
		@ElementCollection
		Set<String> labels = new HashSet<>();
	}

	public static class PrefixTypeContributor implements TypeContributor {
		@Override
		public void contribute(TypeContributions typeContributions, ServiceRegistry serviceRegistry) {
			typeContributions.contributeJdbcType( new PrefixJdbcType() );
		}
	}

	/**
	 * Removes a prefix from every string it extracts.
	 */
	public static class PrefixJdbcType extends VarcharJdbcType {
		@Override
		public <X> ValueExtractor<X> getExtractor(JavaType<X> javaType) {
			return new BasicExtractor<>( javaType, this ) {
				private X withoutPrefix(String value, WrapperOptions options) {
					return javaType.wrap( value == null ? null : value.substring( PREFIX.length() ), options );
				}

				@Override
				protected X doExtract(ResultSet rs, int paramIndex, WrapperOptions options) throws SQLException {
					return withoutPrefix( rs.getString( paramIndex ), options );
				}

				@Override
				protected X doExtract(CallableStatement statement, int index, WrapperOptions options)
						throws SQLException {
					return withoutPrefix( statement.getString( index ), options );
				}

				@Override
				protected X doExtract(CallableStatement statement, String name, WrapperOptions options)
						throws SQLException {
					return withoutPrefix( statement.getString( name ), options );
				}
			};
		}
	}
}
