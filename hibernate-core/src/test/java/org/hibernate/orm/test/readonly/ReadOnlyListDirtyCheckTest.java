package org.hibernate.orm.test.readonly;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OrderColumn;

import org.hibernate.Hibernate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

@DomainModel(annotatedClasses = ReadOnlyListDirtyCheckTest.ListOwner.class)
@SessionFactory
class ReadOnlyListDirtyCheckTest {
	@Test
	void initializingReadOnlyListDoesNotMakeSessionDirty(SessionFactoryScope scope) {
		scope.inTransaction(session -> session.persist(new ListOwner()));

		scope.inTransaction(session -> {
			session.setDefaultReadOnly(true);
			var owner = session.find(ListOwner.class, 1L);
			Hibernate.initialize(owner.dates);

			assertFalse(session.isDirty());
		});
	}

	@Entity(name = "ListOwner")
	static class ListOwner {
		@Id
		Long id = 1L;

		@ElementCollection
		@OrderColumn(name = "list_index")
		List<Date> dates = new ArrayList<>();
	}
}
