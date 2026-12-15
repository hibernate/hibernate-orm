package org.hibernate.boot.mapping.internal.binders;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.MappingException;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.mapping.Column;

/// Aligns positional joins with the identifier's selected attribute positions.
///
/// Original positions retain canonical column identities, independently of later
/// component and physical primary-key ordering.
///
/// @author Steve Ebersole
final class IdentifierColumnOrder {
	private IdentifierColumnOrder() {
	}

	static <T> List<T> orderPositionalJoins(
			List<T> joins,
			List<Column> targetColumns,
			IdentifierBinding identifier,
			BindingState state,
			String role
	) {
		if ( joins.size() < 2 || joins.size() != targetColumns.size() ) {
			return joins;
		}
		final var binding = state.getEntityIdentifierBinding( identifier.entityType() );
		final var originalColumns = binding == null
				? identifier.columns()
				: binding.attributes().stream().flatMap( attribute -> identifier.originalColumnsByAttribute()
						.getOrDefault( attribute.attributeName(), List.of() ).stream() ).toList();
		final var currentColumns = identifier.value().getColumns();
		if ( originalColumns.size() != currentColumns.size() || currentColumns.size() != targetColumns.size() ) {
			throw new MappingException( "Identifier column positions are incomplete for '" + role + "'" );
		}
		final var ordered = new ArrayList<T>( joins.size() );
		for ( var currentColumn : currentColumns ) {
			int originalPosition = -1;
			for ( int i = 0; i < originalColumns.size(); i++ ) {
				if ( originalColumns.get( i ) == currentColumn ) {
					originalPosition = i;
					break;
				}
			}
			if ( originalPosition < 0 ) {
				throw new MappingException( "Could not resolve identifier column position for '" + role + "'" );
			}
			ordered.add( joins.get( originalPosition ) );
		}
		return ordered;
	}
}
