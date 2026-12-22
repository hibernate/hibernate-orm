package org.hibernate.orm.test.boot.logging;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.Formula;
import org.hibernate.boot.mapping.internal.BootMappingBindingLogging;
import org.hibernate.boot.mapping.internal.BootMappingGeneratorLogging;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.logger.LogListener;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.boot.mapping.internal.BootMappingBindingLogging.BOOT_MAPPING_BINDING_LOGGER;
import static org.hibernate.boot.mapping.internal.BootMappingGeneratorLogging.BOOT_MAPPING_GENERATOR_LOGGER;

/// Verifies the mapping traces reported while the boot model is bound.
///
/// @author Steve Ebersole
@DomainModel(annotatedClasses = { BootMappingTraceTests.Widget.class, BootMappingTraceTests.Part.class })
public class BootMappingTraceTests {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void testBindingTraces(DomainModelScope scope) {
		final var messages = collect( scope );

		assertThat( messages ).contains(
				"ORM215301: Resolved identifier generator for [" + Widget.class.getName() + ".id]: SEQUENCE (Widget)"
		);
		assertThat( messages ).contains( "Bound attribute [" + Widget.class.getName() + ".name] to column [widgets.the_name]" );
		assertThat( messages ).contains( "Bound attribute [" + Widget.class.getName() + ".size.width] to column [widgets.w]" );
		assertThat( messages ).contains( "Bound attribute [" + Widget.class.getName() + ".label] to a formula on table [widgets]" );
		assertThat( messages ).anySatisfy( message -> assertThat( message )
				.startsWith( "ORM215101: Applied column override to attribute [" )
				.endsWith( "width]: column w" ) );
		assertThat( messages ).anySatisfy( message -> assertThat( message )
				.startsWith( "Bound collection [" + Widget.class.getName() + ".tags]" )
				.contains( "kind: element collection", "ownership: owner", "storage: collection table" ) );
		assertThat( messages ).noneSatisfy( message -> assertThat( message ).contains( "upper(the_name)" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void associationKindIsIndependentOfStorage(DomainModelScope scope) {
		final var messages = collect( scope );
		final var prefix = "Bound collection [" + Widget.class.getName() + ".";
		assertThat( messages ).anyMatch( message -> message.startsWith(
				prefix + "parts] (kind: one-to-many, ownership: owner, storage: join table,"
		) );
		assertThat( messages ).contains(
				prefix + "extras] (kind: one-to-many, ownership: owner, storage: join table, table: widget_extras)",
				prefix + "shared] (kind: many-to-many, ownership: owner, storage: join table, table: shared_parts)",
				prefix + "owned] (kind: one-to-many, ownership: owner, storage: foreign key, table: parts)"
		);
	}

	private static List<String> collect(DomainModelScope scope) {
		final var messages = new ArrayList<String>();
		final LogListener listener = (level, renderedMessage, thrown) -> messages.add( renderedMessage );
		final var previousBindingLevel = LogManager.getLogger( BootMappingBindingLogging.NAME ).getLevel();
		final var previousGeneratorLevel = LogManager.getLogger( BootMappingGeneratorLogging.NAME ).getLevel();
		LogInspectionHelper.registerListener( listener, BOOT_MAPPING_BINDING_LOGGER );
		LogInspectionHelper.registerListener( listener, BOOT_MAPPING_GENERATOR_LOGGER );
		try {
			Configurator.setLevel( BootMappingBindingLogging.NAME, Level.TRACE );
			Configurator.setLevel( BootMappingGeneratorLogging.NAME, Level.TRACE );
			scope.releaseModel();
			scope.getDomainModel();
		}
		finally {
			Configurator.setLevel( BootMappingBindingLogging.NAME, previousBindingLevel );
			Configurator.setLevel( BootMappingGeneratorLogging.NAME, previousGeneratorLevel );
			LogInspectionHelper.clearAllListeners( BOOT_MAPPING_BINDING_LOGGER );
			LogInspectionHelper.clearAllListeners( BOOT_MAPPING_GENERATOR_LOGGER );
		}
		return messages;
	}

	@Entity(name = "Widget")
	@Table(name = "widgets")
	public static class Widget {
		@Id
		@GeneratedValue
		private Integer id;
		@Column(name = "the_name")
		private String name;
		@Formula("upper(the_name)")
		private String label;
		@Embedded
		@AttributeOverride(name = "width", column = @Column(name = "w"))
		private Size size;
		@ElementCollection
		private List<String> tags;
		@OneToMany
		private List<Part> parts;
		@OneToMany
		@JoinTable(name = "widget_extras")
		private List<Part> extras;
		@ManyToMany
		@JoinTable(name = "shared_parts")
		private List<Part> shared;
		@OneToMany
		@JoinColumn(name = "widget_id")
		private List<Part> owned;
	}

	@Entity(name = "Part")
	@Table(name = "parts")
	public static class Part {
		@Id
		private Integer id;
	}

	@Embeddable
	public static class Size {
		private int width;
		private int height;
	}
}
