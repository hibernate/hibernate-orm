package org.hibernate.boot.mapping.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.JavaSerializationHandling;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Table;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.type.descriptor.java.BasicPluralJavaType;

import static org.hibernate.boot.BootLogging.BOOT_LOGGER;
import static org.hibernate.type.internal.JavaSerializationHelper.findSerializedType;
import static org.hibernate.type.internal.JavaSerializationHelper.getStoredJavaType;

/// Storage facts and policy enforcement shared by live and reconstructed mappings.
///
/// @author Steve Ebersole
@Internal
public final class PersistentValueSerialization {
	private PersistentValueSerialization() {
	}

	public record Finding(List<String> roles, String serializedType, String explanation) {
		public Finding {
			roles = List.copyOf( roles );
		}
	}

	public static List<Finding> analyze(MetadataImplementor metadata) {
		final Map<Table, Map<StorageKey, FindingGroup>> groups = new IdentityHashMap<>();
		for ( var storage : PersistentValueGraph.from( metadata ) ) {
			final var value = storage.value();
			final var resolution = value.requireResolution();
			final var serialized = findSerializedType( resolution, value.getAggregateColumn() != null );
			final var declaration = canonicalDeclaration( value );
			if ( serialized == null ) {
				continue;
			}
			final var stored = getStoredJavaType( resolution );
			final var converter = resolution.getValueConverter();
			final var message = new StringBuilder();
			for ( var column : storage.selectables() ) {
				message.append( column.isFormula() ? "formula '" : "column '" );
				if ( !column.isFormula() ) {
					message.append( PersistentValueGraph.tableLabel( storage.table() ) ).append( '.' );
				}
				message.append( column.getText() ).append( "', " );
			}
			message.append( "domain Java type '" ).append( resolution.getDomainJavaType().getTypeName() )
					.append( "', stored Java type '" ).append( stored.getTypeName() ).append( "'. " );
			if ( converter instanceof JpaAttributeConverter<?, ?> jpa ) {
				message.append( "Converter '" ).append( jpa.getConverterJavaType().getTypeName() )
						.append( "' produces a relational type requiring Java serialization. " )
						.append( "Convert to a supported nonserialized relational type instead. " );
			}
			else if ( value.getAggregateColumn() != null ) {
				message.append( "The aggregate member's encoded value requires Java serialization. " )
						.append( "Use an aggregate-compatible member mapping or nonserialized conversion. " );
			}
			else if ( stored instanceof BasicPluralJavaType<?> ) {
				message.append( "The array/basic collection representation or its elements require Java serialization. " )
						.append( "Consider supported native plural storage or explicit JSON with compatible element mappings; see '" )
						.append( MappingSettings.PREFERRED_ARRAY_JDBC_TYPE ).append( "'. " );
			}
			else {
				message.append( "Serializable fallback has no nonserialized storage conversion. " );
			}
			if ( declaration != value ) {
				message.append( "Change the canonical relational declaration '" )
						.append( declaration.getMappingRole() == null ? declaration.getGenericStorageHierarchyName()
								: declaration.getMappingRole().getFullPath() )
						.append( "'; changing only a concrete application descriptor may retain its codec. " );
			}
			message.append( "Use a JavaType with nonserialized conversion and a compatible JDBC mapping, " )
					.append( "an attribute converter to a supported nonserialized type, " )
					.append( value.getAggregateColumn() == null ? "an embeddable, " : "an aggregate-compatible member mapping, " )
					.append( "or '@JdbcTypeCode(SqlTypes.JSON)' where the dialect and aggregate context support it. " )
					.append( "Registering a descriptor or converter which still serializes does not avoid serialization." );
			final var storageConverter = declaration.requireResolution().getValueConverter();
			final var key = new StorageKey(
					storage.selectables().stream().map( selectable -> selectable.getText() ).toList(),
					serialized.getTypeName(),
					storageConverter instanceof JpaAttributeConverter<?, ?> jpa ? jpa.getConverterJavaType().getTypeName()
							: storageConverter == null ? "" : storageConverter.getClass().getName(),
					value.getAggregateColumn() == null ? "" : value.getAggregateColumn().getText() + "#"
							+ ( declaration.getMappingRole() == null
									? storage.primaryRole().getFullPath() : declaration.getMappingRole().getFullPath() )
			);
			final var group = groups.computeIfAbsent( storage.table(), ignored -> new LinkedHashMap<>() )
					.computeIfAbsent( key, ignored -> new FindingGroup( serialized.getTypeName() ) );
			group.roles.addAll( storage.roles() );
			group.details.add( message.toString() );
		}
		final var findings = new ArrayList<Finding>();
		groups.values().forEach( table -> table.values().forEach( group -> findings.add( group.finding() ) ) );
		findings.sort( Comparator.comparing( (Finding finding) -> finding.roles().get( 0 ) ).thenComparing( Finding::explanation ) );
		return List.copyOf( findings );
	}

	private record StorageKey(List<String> columns, String type, String converter, String aggregate) {
	}

	private static final class FindingGroup {
		private final String serializedType;
		private final TreeSet<String> roles = new TreeSet<>();
		private final TreeSet<String> details = new TreeSet<>();

		private FindingGroup(String serializedType) {
			this.serializedType = serializedType;
		}

		private Finding finding() {
			return new Finding(
					List.copyOf( roles ), serializedType,
					"attribute '" + String.join( "', '", roles ) + "', " + String.join( " ", details )
			);
		}
	}

	private static BasicValue canonicalDeclaration(BasicValue value) {
		final Set<BasicValue> visited = Collections.newSetFromMap( new IdentityHashMap<>() );
		while ( value.getRelationalDeclaration() != null ) {
			if ( !visited.add( value ) ) {
				throw new MappingException( "Cyclic canonical relational declaration at '" + value.getMappingRole() + "'" );
			}
			value = value.getRelationalDeclaration();
		}
		return value;
	}

	public static List<Finding> validate(
			MetadataImplementor metadata,
			JavaSerializationHandling handling,
			boolean reportWarnings
	) {
		final var findings = analyze( metadata );
		if ( !findings.isEmpty() && handling == JavaSerializationHandling.DISALLOW ) {
			final var message = new StringBuilder( "Java serialization of persistent values is disallowed, but is required by:" );
			findings.forEach( finding -> message.append( "\n  - " ).append( finding.explanation() ) );
			throw new MappingException( message.append( "\nTo permit this representation, set '" )
					.append( MappingSettings.JAVA_SERIALIZATION ).append( "' to 'allow' or 'warn'; " )
					.append( "permission does not eliminate Java serialization." ).toString() );
		}
		if ( handling == JavaSerializationHandling.WARN && reportWarnings ) {
			findings.forEach( finding -> BOOT_LOGGER.javaSerializationOfAttribute( finding.explanation(), MappingSettings.JAVA_SERIALIZATION ) );
		}
		return findings;
	}
}
