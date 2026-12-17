package org.hibernate.orm.test.hql;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.type.SqlTypes;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static jakarta.persistence.EnumType.ORDINAL;
import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = NativeOrdinalEnumFunctionTest.NativeEnumEntity.class)
@SessionFactory
@ServiceRegistry(settings = @Setting(name = AvailableSettings.PREFER_NATIVE_ENUM_TYPES, value = "true"))
@RequiresDialect(H2Dialect.class)
@RequiresDialect(MySQLDialect.class)
@JiraKey("HHH-19634")
class NativeOrdinalEnumFunctionTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		final var mapping = (BasicValuedModelPart) scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( NativeEnumEntity.class ).findAttributeMapping( "kind" );
		assertThat( mapping.getJdbcMapping().getJdbcType().getDefaultSqlTypeCode() )
				.isEqualTo( SqlTypes.ORDINAL_ENUM );
		scope.inTransaction( session -> {
			for ( Kind kind : Kind.values() ) {
				session.persist( new NativeEnumEntity( kind.ordinal() + 1, kind ) );
			}
			session.persist( new NativeEnumEntity( 4, null ) );
		} );
	}

	@Test
	void ordinalProjection(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createQuery(
				"select ordinal(e.kind) from NativeEnumEntity e order by e.id", Integer.class )
				.getResultList() ).containsExactly( 0, 1, 2, null ) );
	}

	@ParameterizedTest
	@EnumSource(Kind.class)
	void ordinalPredicate(Kind kind, SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createQuery(
				"select e.kind from NativeEnumEntity e where ordinal(e.kind) = :ordinal", Kind.class )
				.setParameter( "ordinal", kind.ordinal() )
				.getSingleResult() ).isEqualTo( kind ) );
	}

	enum Kind {
		ZETA, ALPHA, MIDDLE
	}

	@Entity(name = "NativeEnumEntity")
	static class NativeEnumEntity {
		@Id
		private int id;

		@Enumerated(ORDINAL)
		@Column(name = "enum_value")
		private Kind kind;

		NativeEnumEntity() {
		}

		NativeEnumEntity(int id, Kind kind) {
			this.id = id;
			this.kind = kind;
		}
	}
}
