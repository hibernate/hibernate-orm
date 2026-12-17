package org.hibernate.orm.test.exception;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.FlushSettings;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel(annotatedClasses = NonBatchedUpdateConstraintViolationTest.Item.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.STATEMENT_BATCH_SIZE, value = "0"),
		@Setting(name = FlushSettings.FLUSH_QUEUE_TYPE, value = "legacy")
})
@SessionFactory
class NonBatchedUpdateConstraintViolationTest {
	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Item( 1L, "a" ) );
			session.persist( new Item( 2L, "b" ) );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21315")
	void managedUpdateIsNotRetried(SessionFactoryScope scope) {
		scope.inSession( session -> {
			var transaction = session.beginTransaction();
			try {
				session.find( Item.class, 2L ).code = "a";
				var exception = assertThrows( ConstraintViolationException.class, session::flush );
				assertThat( exception.getSuppressed() ).isEmpty();
			}
			finally {
				transaction.rollback();
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21315")
	void statelessUpdateIsNotRetried(SessionFactoryScope scope) {
		scope.inStatelessSession( session -> {
			var transaction = session.beginTransaction();
			try {
				var item = session.find( Item.class, 2L );
				item.code = "a";
				var exception = assertThrows( ConstraintViolationException.class, () -> session.update( item ) );
				assertThat( exception.getSuppressed() ).isEmpty();
			}
			finally {
				transaction.rollback();
			}
		} );
	}

	@Entity(name = "Item")
	@Table(name = "non_batched_update_item")
	static class Item {
		@Id
		Long id;

		@Column(unique = true, nullable = false)
		String code;

		Item() {
		}

		Item(Long id, String code) {
			this.id = id;
			this.code = code;
		}
	}
}
