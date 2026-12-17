package org.hibernate.cfg;

import org.hibernate.HibernateException;
import org.hibernate.Incubating;

/// Specifies whether Hibernate may use Java serialization to store and read persistent values,
/// that is, values of `Serializable` types with no other mapping, and arrays and basic collections
/// stored in a binary column.
///
/// This does not affect copies and comparisons of values in memory.
///
/// @see MappingSettings#JAVA_SERIALIZATION
///
/// @author Steve Ebersole
/// @since 8.0
@Incubating(since = "8.0")
public enum JavaSerializationHandling {
	/// Use Java serialization where a mapping requires it.
	ALLOW,
	/// Use Java serialization where a mapping requires it, and log a warning.
	WARN,
	/// Reject mappings and conversions which require Java serialization. This is the default.
	DISALLOW;

	/// Interpret the configured value of [MappingSettings#JAVA_SERIALIZATION].
	///
	/// @param value an instance of this enum, its name ignoring case, or `null` for the default
	///
	/// @throws HibernateException if the value is not recognized
	public static JavaSerializationHandling interpret(Object value) {
		if ( value == null ) {
			return DISALLOW;
		}
		else if ( value instanceof JavaSerializationHandling handling ) {
			return handling;
		}
		else if ( value instanceof String string ) {
			for ( var handling : values() ) {
				if ( handling.name().equalsIgnoreCase( string.trim() ) ) {
					return handling;
				}
			}
		}
		throw new HibernateException( "Unrecognized value for '" + MappingSettings.JAVA_SERIALIZATION + "': " + value
				+ " (should be 'allow', 'warn', or 'disallow')" );
	}
}
