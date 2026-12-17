package org.hibernate.orm.test.mapping.basic;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.TimeZoneColumn;
import org.hibernate.annotations.TimeZoneStorage;
import org.hibernate.annotations.TimeZoneStorageType;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-21198")
@DomainModel(annotatedClasses = TimeZoneStorageQuotedColumnTest.Event.class)
class TimeZoneStorageQuotedColumnTest {
	@Test
	void columnNames(DomainModelScope scope) {
		scope.withHierarchy( Event.class, entity -> {
			assertThat( entity.getTable().getColumns() )
					.extracting( org.hibernate.mapping.Column::getQuotedName )
					.containsExactlyInAnyOrder(
							"id", "`createdAt`", "`createdAt_tz`", "`updatedAt`", "`updatedAt_tz`",
							"plainDate", "plainDate_tz", "`explicitDate`", "`customOffset`" );
		} );
	}

	@Test
	@SessionFactory
	void roundTrip(SessionFactoryScope scope) {
		final var dateTime = OffsetDateTime.parse( "2026-01-15T12:30:00+05:45" );
		scope.inTransaction( session -> {
			final var event = new Event();
			event.id = 1L;
			event.createdAt = dateTime;
			event.updatedAt = dateTime;
			event.plainDate = dateTime;
			event.explicitDate = dateTime;
			session.persist( event );
		} );
		scope.inTransaction( session -> {
			final var event = session.find( Event.class, 1L );
			assertThat( event.createdAt ).isEqualTo( dateTime );
			assertThat( event.updatedAt ).isEqualTo( dateTime );
			assertThat( event.plainDate ).isEqualTo( dateTime );
			assertThat( event.explicitDate ).isEqualTo( dateTime );
			session.remove( event );
		} );
	}

	@Entity(name = "Event")
	static class Event {
		@Id
		long id;

		@TimeZoneStorage(TimeZoneStorageType.COLUMN)
		@Column(name = "`createdAt`")
		OffsetDateTime createdAt;

		@TimeZoneStorage(TimeZoneStorageType.COLUMN)
		@Column(name = "\"updatedAt\"")
		OffsetDateTime updatedAt;

		@TimeZoneStorage(TimeZoneStorageType.COLUMN)
		@Column(name = "plainDate")
		OffsetDateTime plainDate;

		@TimeZoneStorage(TimeZoneStorageType.COLUMN)
		@Column(name = "`explicitDate`")
		@TimeZoneColumn(name = "`customOffset`")
		OffsetDateTime explicitDate;
	}
}
