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
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.mapping.Any;
import org.hibernate.mapping.AppliedMappingPart;
import org.hibernate.mapping.AuxiliaryTableHolder;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.IdentifierCollection;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.NamedTable;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Selectable;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.Value;

/// Completed persistent storage, excluding declaration-only metamodel projections.
///
/// @author Steve Ebersole
@Internal
public final class PersistentValueGraph {
	private final IdentityHashMap<BasicValue, TreeSet<String>> roles = new IdentityHashMap<>();
	private final Set<Value> visited = Collections.newSetFromMap( new IdentityHashMap<>() );
	private final Set<Column> coveredColumns = Collections.newSetFromMap( new IdentityHashMap<>() );
	private final Set<Value> aggregateWrappers = Collections.newSetFromMap( new IdentityHashMap<>() );
	private final Set<Value> visitedDeclarations = Collections.newSetFromMap( new IdentityHashMap<>() );
	private final Set<BasicValue> declarationProjections = Collections.newSetFromMap( new IdentityHashMap<>() );

	private final Map<BasicValue, MappingRole> auxiliaryRoles = new IdentityHashMap<>();
	private final Map<BasicValue, TreeSet<String>> auxiliaryAliases = new IdentityHashMap<>();
	private final Map<BasicValue, Map<Table, Map<String, Selectable>>> locations = new IdentityHashMap<>();
	private final boolean requireResolution;

	private PersistentValueGraph(boolean requireResolution) {
		this.requireResolution = requireResolution;
	}

	public record Storage(
			BasicValue value,
			List<String> roles,
			Table table,
			List<Selectable> selectables,
			MappingRole primaryRole
	) {
		public Storage {
			roles = List.copyOf( roles );
			selectables = List.copyOf( selectables );
		}
	}

	public static List<Storage> from(MetadataImplementor metadata) {
		return from( metadata, true );
	}

	/// Enumerates storage while archive resolutions are not yet reconstructed.
	public static List<Storage> forRestorationIndex(MetadataImplementor metadata) {
		return from( metadata, false );
	}

	private static List<Storage> from(MetadataImplementor metadata, boolean requireResolution) {
		final var graph = new PersistentValueGraph( requireResolution );
		for ( var declaration : metadata.getMappedSuperclassMappingsCopy() ) {
			declaration.getDeclaredProperties().forEach( property -> graph.declaration( property.getValue() ) );
			final var identifier = declaration.getDeclaredIdentifierProperty();
			final var version = declaration.getDeclaredVersion();
			graph.declaration( identifier == null ? null : identifier.getValue() );
			graph.declaration( version == null ? null : version.getValue() );
			graph.declaration( declaration.getDeclaredIdentifierMapper() );
		}
		for ( var entity : metadata.getEntityBindings() ) {
			final var owner = MappingRole.entity( entity.getEntityName() );
			graph.auxiliary( entity, owner );
			entity.getJoins().forEach( join -> graph.auxiliary( join, owner ) );
		}
		metadata.getCollectionBindings().forEach( collection -> graph.auxiliary( collection, MappingRole.collection( collection.getRole() ) ) );
		for ( var entity : metadata.getEntityBindings() ) {
			graph.visit( entity.getIdentifier(), entity.getEntityName() + "#identifier" );
			graph.visit( entity.getIdentifierMapper(), entity.getEntityName() + "#identifier-mapper" );
			graph.visit( entity.getDiscriminator(), entity.getEntityName() + "#discriminator" );
			graph.property( entity.getVersion() );
			entity.getPropertyClosure().forEach( graph::property );
			entity.getJoins().forEach( join -> {
				graph.visit( join.getKey(), entity.getEntityName() + "#join-key" );
				join.getProperties().forEach( graph::property );
			} );
		}
		for ( var collection : metadata.getCollectionBindings() ) {
			final var role = collection.getRole();
			graph.visit( collection.getKey(), role + "#key" );
			graph.visit( collection.getElement(), role + "#element" );
			if ( collection instanceof IndexedCollection indexed ) {
				graph.visit( indexed.getIndex(), role + "#index" );
			}
			if ( collection instanceof IdentifierCollection identified ) {
				graph.visit( identified.getIdentifier(), role + "#identifier" );
			}
		}
		// Generated/auxiliary storage need not have a corresponding Property.
		for ( var table : metadata.collectTableMappings() ) {
			for ( var column : table.getColumns() ) {
				if ( graph.aggregateWrappers.contains( column.getValue() )
						|| graph.declarationProjections.contains( column.getValue() ) ) {
					continue;
				}
				if ( !graph.coveredColumns.contains( column )
						|| column.getValue() instanceof BasicValue basic && basic.getMappingRole() != null ) {
					graph.visit( column.getValue(), table.getName() + "." + column.getName() );
					if ( column.getValue() instanceof BasicValue basic ) {
						graph.location( basic, table, column );
					}
				}
			}
		}
		final var result = new ArrayList<Storage>();
		graph.roles.forEach( (value, roles) -> {
			final var locations = graph.locations.get( value );
			if ( locations == null ) {
				if ( requireResolution ) {
					throw new IllegalStateException( "Persistent value has no completed storage for role '" + roles.first() + "'" );
				}
				// The archive index already includes unresolved ordinary values. Its
				// handoff validator retains responsibility for their resolution error.
				return;
			}
			locations.forEach( (table, selectables) -> result.add( new Storage(
					value, List.copyOf( roles ), table, List.copyOf( selectables.values() ),
					value.getMappingRole() == null ? graph.auxiliaryRoles.get( value ) : value.getMappingRole()
			) ) );
		} );
		result.sort( Comparator.comparing( storage -> storage.roles().get( 0 ) ) );
		return List.copyOf( result );
	}

	private void auxiliary(AuxiliaryTableHolder holder, MappingRole owner) {
		holder.visitAuxiliaryColumns( (name, column) -> auxiliary( column, owner, name ) );
		final var primary = holder instanceof PersistentClass entity ? entity.getTable()
				: holder instanceof Join join ? join.getTable()
				: holder instanceof Collection collection ? collection.getCollectionTable() : null;
		if ( holder.getAuxiliaryTable() != null && holder.getAuxiliaryTable() != primary ) {
			holder.getAuxiliaryTable().getColumns().forEach( column -> auxiliary( column, owner, column.getName() ) );
		}
	}

	private void auxiliary(Column column, MappingRole owner, String name) {
		if ( column != null && column.getValue() instanceof BasicValue basic && basic.getMappingRole() == null ) {
			final var role = owner.append( MappingRole.PartKind.JOIN,
					"auxiliary:" + tableLabel( basic.getColumnContainer().requireTable() ) ).appendAttribute( name );
			auxiliaryRoles.merge( basic, role, (left, right) -> left.getFullPath().compareTo( right.getFullPath() ) <= 0 ? left : right );
			auxiliaryAliases.computeIfAbsent( basic, ignored -> new TreeSet<>() ).add( role.getFullPath() );
		}
	}

	public static String tableLabel(Table table) {
		return table instanceof NamedTable named ? named.getExportIdentifier() : table.getName();
	}

	private void location(BasicValue value, Table table, Selectable selectable) {
		locations.computeIfAbsent( value, ignored -> new IdentityHashMap<>() )
				.computeIfAbsent( table, ignored -> new LinkedHashMap<>() )
				.putIfAbsent( selectable.getText(), selectable );
	}

	private void property(Property property) {
		if ( property == null ) {
			return;
		}
		if ( property.isGeneric() && property.getMappingRole() == null ) {
			declaration( property.getValue() );
			return;
		}
		final var role = property.getMappingRole();
		if ( role != null ) {
			final var part = role.getLocalPart();
			if ( part == null || part.kind() == MappingRole.PartKind.ATTRIBUTE
					&& !property.getName().equals( part.name() ) ) {
				throw new MappingException( "Property '" + property.getName() + "' has inconsistent applied role '" + role + "'" );
			}
		}
		visit( property.getValue(), property.getName() );
		if ( role != null && property.getValue() instanceof BasicValue basic ) {
			roles.get( basic ).add( role.getFullPath() );
		}
	}

	private void declaration(Value value) {
		if ( value == null || !visitedDeclarations.add( value ) ) {
			return;
		}
		if ( value instanceof BasicValue basic ) {
			if ( basic.getMappingRole() == null ) {
				declarationProjections.add( basic );
			}
		}
		else if ( value instanceof Component component ) {
			component.getProperties().forEach( property -> declaration( property.getValue() ) );
			declaration( component.getDiscriminator() );
		}
		else if ( value instanceof Any any ) {
			declaration( any.getDiscriminatorDescriptor() );
			declaration( any.getKeyDescriptor() );
		}
	}

	private void visit(Value value, String context) {
		if ( value == null ) {
			return;
		}
		if ( value instanceof BasicValue basic ) {
			final var role = basic.getMappingRole() == null ? auxiliaryRoles.get( basic ) : basic.getMappingRole();
			if ( role == null ) {
				throw new MappingException( "Persistent storage has no applied mapping role: " + context );
			}
			final var appliedRoles = roles.computeIfAbsent( basic, ignored -> new TreeSet<>() );
			appliedRoles.add( role.getFullPath() );
			if ( auxiliaryAliases.containsKey( basic ) ) {
				appliedRoles.addAll( auxiliaryAliases.get( basic ) );
			}
			coverColumns( basic );
			basic.getSelectables().forEach( selectable -> location( basic, basic.getColumnContainer().requireTable(), selectable ) );
			if ( requireResolution ) {
				basic.requireResolution();
			}
			return;
		}
		if ( !visited.add( value ) ) {
			return;
		}
		if ( value instanceof Component component ) {
			if ( component.getAggregateColumn() != null ) {
				aggregateWrappers.add( component.getAggregateColumn().getValue() );
				coveredColumns.add( component.getAggregateColumn() );
			}
			component.getProperties().forEach( this::property );
			visit( component.getDiscriminator(), context + "#discriminator" );
		}
		else if ( value instanceof Any any ) {
			visit( any.getDiscriminatorDescriptor(), context + "#discriminator" );
			visit( any.getKeyDescriptor(), context + "#key" );
		}
		else if ( value instanceof AppliedMappingPart ) {
			coverColumns( value );
		}
	}

	private void coverColumns(Value value) {
		for ( var selectable : value.getSelectables() ) {
			if ( selectable instanceof Column column ) {
				coveredColumns.add( column );
			}
		}
	}
}
