package org.hibernate.orm.test.query.hql;

import org.hibernate.cfg.AvailableSettings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@JiraKey("HHH-11472")
@ServiceRegistry(settings = @Setting(name = AvailableSettings.JPA_QUERY_COMPLIANCE, value = "true"))
@DomainModel(annotatedClasses = BooleanPredicateEqualityTest.Item.class)
@SessionFactory
class BooleanPredicateEqualityJpaComplianceTest {
	@Test
	void ordinaryComparisonsRemainValid(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createQuery( "select i from BooleanEqualityItem i where true = true",
					BooleanPredicateEqualityTest.Item.class ).getResultList() ).isEmpty();
			assertThat( session.createQuery( "select i from BooleanEqualityItem i where (i.id) = (i.id)",
					BooleanPredicateEqualityTest.Item.class ).getResultList() ).isEmpty();
		} );
	}

	@Test
	void predicateEqualityIsAnHqlExtension(SessionFactoryScope scope) {
		scope.inSession( session -> assertThatThrownBy( () -> session.createQuery(
				"select i from BooleanEqualityItem i where (1 > 2) = (3 > 4)",
				BooleanPredicateEqualityTest.Item.class
		) ).isInstanceOf( IllegalArgumentException.class ) );
	}
}
