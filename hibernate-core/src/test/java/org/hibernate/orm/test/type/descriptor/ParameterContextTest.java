package org.hibernate.orm.test.type.descriptor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.JdbcType;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies which {@link ParameterContext} is passed to a {@link ValueBinder}.
 */
@JiraKey("HHH-21359")
@SessionFactory
@DomainModel(annotatedClasses = ParameterContextTest.ContextEntity.class)
public class ParameterContextTest {

	static final List<String> BINDINGS = new ArrayList<>();

	@BeforeEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		BINDINGS.clear();
	}

	@Test
	void insert(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "plain", "transformed" ) ) );
		assertEquals(
				List.of( "plain=DIRECT_COLUMN_VALUE", "transformed=OTHER" ),
				BINDINGS.stream().sorted().toList()
		);
	}

	@Test
	void update(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "a", "b" ) ) );
		BINDINGS.clear();
		scope.inTransaction( s -> {
			final ContextEntity entity = s.find( ContextEntity.class, 1 );
			entity.plain = "plain";
			entity.transformed = "transformed";
		} );
		assertEquals(
				List.of( "plain=DIRECT_COLUMN_VALUE", "transformed=OTHER" ),
				BINDINGS.stream().sorted().toList()
		);
	}

	@Test
	void statelessInsertAndUpdate(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ContextEntity( 1, "a", "b" ) ) );
		assertEquals( List.of( "a=DIRECT_COLUMN_VALUE", "b=OTHER" ), BINDINGS.stream().sorted().toList() );
		BINDINGS.clear();
		scope.inStatelessTransaction( s -> s.update( new ContextEntity( 1, "c", "d" ) ) );
		assertEquals( List.of( "c=DIRECT_COLUMN_VALUE", "d=OTHER" ), BINDINGS.stream().sorted().toList() );
	}

	/**
	 * In a restriction, a parameter is never a direct column value
	 */
	@Test
	void restriction(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createSelectionQuery( "from ContextEntity where plain = :p", ContextEntity.class )
				.setParameter( "p", "plain" )
				.getResultList() );
		assertEquals( List.of( "plain=OTHER" ), BINDINGS );
	}

	@Entity(name = "ContextEntity")
	@Table(name = "ParameterContextEntity")
	static class ContextEntity {
		@Id
		int id;
		@JdbcType(RecordingJdbcType.class)
		String plain;
		@JdbcType(RecordingJdbcType.class)
		@Column(name = "transformed_")
		@ColumnTransformer(write = "lower(?)")
		String transformed;

		ContextEntity() {
		}

		ContextEntity(int id, String plain, String transformed) {
			this.id = id;
			this.plain = plain;
			this.transformed = transformed;
		}
	}

	public static class RecordingJdbcType extends VarcharJdbcType {
		@Override
		public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
			return new BasicBinder<>( javaType, this ) {
				@Override
				protected void doBind(
						PreparedStatement st,
						X value,
						int index,
						WrapperOptions options,
						ParameterContext context) throws SQLException {
					BINDINGS.add( value + "=" + context );
					doBind( st, value, index, options );
				}

				@Override
				protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
						throws SQLException {
					st.setString( index, javaType.unwrap( value, String.class, options ) );
				}

				@Override
				protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
						throws SQLException {
					st.setString( name, javaType.unwrap( value, String.class, options ) );
				}
			};
		}
	}
}
