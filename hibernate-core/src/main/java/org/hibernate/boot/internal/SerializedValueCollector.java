package org.hibernate.boot.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.MappingException;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Table;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.boot.BootLogging.BOOT_LOGGER;
import static org.hibernate.type.internal.JavaSerializationHelper.findSerializedType;
import static org.hibernate.type.internal.JavaSerializationHelper.getStoredJavaType;

/// Collects the values which are stored using Java serialization while the boot model
/// is built, and reports them according to [MappingSettings#JAVA_SERIALIZATION].
///
/// @author Steve Ebersole
public final class SerializedValueCollector {
	private final JavaSerializationHandling handling;

	// null once the values were reported
	private List<BasicValue> values = new ArrayList<>();

	SerializedValueCollector(JavaSerializationHandling handling) {
		this.handling = handling;
	}

	public static void validate(
			Iterable<BasicValue> values,
			TypeConfiguration typeConfiguration,
			JavaSerializationHandling handling
	) {
		final var collector = new SerializedValueCollector( handling );
		values.forEach( collector::register );
		collector.report( typeConfiguration );
	}

	void register(BasicValue value) {
		// Values which are resolved after the boot model is complete are the generic
		// declarations of attributes, as needed by the JPA metamodel. No column uses
		// them, so they must not be reported.
		if ( values != null && handling != JavaSerializationHandling.ALLOW ) {
			values.add( value );
		}
	}

	void report(TypeConfiguration typeConfiguration) {
		// the key is the description, as the same attribute might be registered more than once
		final Map<String, String> typeNamesByDescription = new LinkedHashMap<>();
		for ( var value : values ) {
			final var resolution = value.getResolution();
			final var serializedType = findSerializedType( resolution, value.getAggregateColumn() != null );
			if ( serializedType != null ) {
				final String storedTypeName = getStoredJavaType( resolution ).getTypeName();
				typeNamesByDescription.put( describe( value, storedTypeName ), serializedType.getTypeName() );
			}
		}
		values = null;

		if ( !typeNamesByDescription.isEmpty() ) {
			if ( handling == JavaSerializationHandling.DISALLOW ) {
				throw new MappingException( errorMessage( typeNamesByDescription ) );
			}
			typeNamesByDescription.forEach( (description, typeName) -> {
				BOOT_LOGGER.javaSerializationOfAttribute( description, MappingSettings.JAVA_SERIALIZATION );
				typeConfiguration.registerJavaSerializedType( typeName );
			} );
		}
	}

	private static String describe(BasicValue value, String typeName) {
		final var description = new StringBuilder();
		final var role = value.getMappingRole();
		final String attributeName = role != null ? role.getFullPath()
				: value.getOwnerName() == null ? null : value.getOwnerName() + "." + value.getPropertyName();
		if ( attributeName != null ) {
			description.append( "attribute '" ).append( attributeName ).append( "', " );
		}
		final var table = value.getColumnContainer() instanceof Table relationalTable ? relationalTable : null;
		for ( Selectable selectable : value.getSelectables() ) {
			if ( selectable.isFormula() ) {
				description.append( "formula '" ).append( selectable.getText() ).append( "'" );
			}
			else {
				description.append( "column '" );
				if ( table != null ) {
					description.append( table.getName() ).append( '.' );
				}
				description.append( selectable.getText() ).append( "'" );
			}
			description.append( ", " );
		}
		return description.append( "Java type '" ).append( typeName ).append( "'" ).toString();
	}

	private static String errorMessage(Map<String, String> typeNamesByDescription) {
		final var message = new StringBuilder( "Java serialization of persistent values is disallowed, but is required by:" );
		for ( String description : typeNamesByDescription.keySet() ) {
			message.append( "\n  - " ).append( description );
		}
		return message
				.append( "\nUse an attribute converter, '@JdbcTypeCode(SqlTypes.JSON)', or an embeddable type instead" )
				.append( " (for arrays, see also '" ).append( MappingSettings.PREFERRED_ARRAY_JDBC_TYPE )
				.append( "'), or set '" ).append( MappingSettings.JAVA_SERIALIZATION )
				.append( "' to 'allow' or 'warn'" )
				.toString();
	}
}
