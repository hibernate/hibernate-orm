package org.hibernate.orm.test.type.descriptor;

import org.hibernate.orm.test.type.descriptor.ParameterContextTest.ContextEntity;
import org.hibernate.sql.spi.ParameterMarkerStrategy;
import org.hibernate.testing.orm.junit.DialectContext;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.hibernate.orm.test.type.descriptor.ParameterContextTest.BINDINGS;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// Verifies which [ParameterContext] is passed to a binder when native parameter markers are used,
/// in which case all occurrences of a query parameter share a single binder.
@JiraKey("HHH-21359")
@ServiceRegistry(services = @ServiceRegistry.Service(
		role = ParameterMarkerStrategy.class,
		impl = ParameterContextNativeMarkerTest.NativeParameterMarkerStrategy.class
))
@SessionFactory
@DomainModel(annotatedClasses = ContextEntity.class)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNonStandardNativeParameterRendering.class)
public class ParameterContextNativeMarkerTest {

	@BeforeEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		BINDINGS.clear();
	}

	@Test
	void insertAndUpdate(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "plain", "transformed" ) ) );
		assertEquals(
				List.of( "plain=DIRECT_COLUMN_VALUE", "transformed=OTHER" ),
				BINDINGS.stream().sorted().toList()
		);
		BINDINGS.clear();
		scope.inTransaction( s -> s.find( ContextEntity.class, 1 ).plain = "updated" );
		assertEquals(
				List.of( "transformed=OTHER", "updated=DIRECT_COLUMN_VALUE" ),
				BINDINGS.stream().sorted().toList()
		);
	}

	@Test
	void hqlUpdate(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery( "update ContextEntity set plain = :p where id = 1" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=DIRECT_COLUMN_VALUE" ), BINDINGS );
	}

	/// The single binder of the parameter must not claim a context which is only valid for one occurrence
	@Test
	void hqlUpdateSameParameterInRestriction(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery( "update ContextEntity set plain = :p where plain <> :p" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=OTHER" ), BINDINGS );
	}

	@Test
	void hqlUpdateSameParameterInAssignments(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery( "update ContextEntity set plain = :p, other = :p" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=DIRECT_COLUMN_VALUE" ), BINDINGS );
	}

	public static class NativeParameterMarkerStrategy implements ParameterMarkerStrategy {
		@Override
		public String createMarker(int position, JdbcType jdbcType) {
			return DialectContext.getDialect().getNativeParameterMarkerStrategy().createMarker( position, jdbcType );
		}
	}
}
