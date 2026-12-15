package org.hibernate.tool.schema;

import java.util.Locale;
import java.util.Map;

import org.hibernate.Incubating;
import org.hibernate.cfg.SchemaToolingSettings;

/// Determines which differences in column nullability are reported by
/// {@linkplain Action#VALIDATE schema validation}.
///
/// Whether the database or the mapping should be considered authoritative depends on
/// the application, so each direction may be enabled separately.
///
/// @see SchemaToolingSettings#NULLABILITY_VALIDATION
///
/// @since 8.1
@Incubating(since = "8.1")
public enum NullabilityValidation {
	/// Nullability is not validated.
	NONE,
	/// Report columns which are `not null` in the database, but nullable in the mapping.
	/// Hibernate might write a null value to such a column, which the database rejects.
	DATABASE,
	/// Report columns which are `not null` in the mapping, but nullable in the database.
	/// The database does not enforce the constraint declared by the mapping.
	MAPPING,
	/// Report columns whose nullability differs in either direction.
	BOTH;

	/// Whether a column which is `not null` in the database, but nullable in the mapping,
	/// is reported.
	public boolean validatesDatabaseConstraints() {
		return this == DATABASE || this == BOTH;
	}

	/// Whether a column which is `not null` in the mapping, but nullable in the database,
	/// is reported.
	public boolean validatesMappingConstraints() {
		return this == MAPPING || this == BOTH;
	}

	public static NullabilityValidation interpret(Map<String, Object> configurationValues) {
		final Object setting = configurationValues.get( SchemaToolingSettings.NULLABILITY_VALIDATION );
		if ( setting == null || setting instanceof String string && string.isBlank() ) {
			return NONE;
		}
		else if ( setting instanceof NullabilityValidation validation ) {
			return validation;
		}
		else {
			return valueOf( setting.toString().trim().toUpperCase( Locale.ROOT ) );
		}
	}
}
