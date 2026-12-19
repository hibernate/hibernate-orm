package org.hibernate.tool.schema.extract.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.tool.schema.extract.spi.ColumnInformation;
import org.hibernate.tool.schema.extract.spi.IndexInformation;
import org.hibernate.tool.schema.spi.SchemaManagementException;

/**
 * @author Steve Ebersole
 */
public class IndexInformationImpl implements IndexInformation {
	private final Identifier indexIdentifier;
	private final List<ColumnInformation> columnList;
	private final Boolean unique;
	private final String filterCondition;

	public IndexInformationImpl(Identifier indexIdentifier, List<ColumnInformation> columnList) {
		this( indexIdentifier, columnList, null, null );
	}

	public IndexInformationImpl(
			Identifier indexIdentifier,
			List<ColumnInformation> columnList,
			Boolean unique,
			String filterCondition) {
		this.indexIdentifier = indexIdentifier;
		this.columnList = columnList;
		this.unique = unique;
		this.filterCondition = filterCondition;
	}

	@Override
	public @Nonnull Identifier getIndexIdentifier() {
		return indexIdentifier;
	}

	@Override
	public @Nonnull List<ColumnInformation> getIndexedColumns() {
		return columnList;
	}

	@Override
	public @Nullable Boolean isUnique() {
		return unique;
	}

	@Override
	public @Nullable String getFilterCondition() {
		return filterCondition;
	}

	public static Builder builder(Identifier indexIdentifier) {
		return new Builder( indexIdentifier );
	}

	public static class Builder {
		private final Identifier indexIdentifier;
		private final List<ColumnInformation> columnList = new ArrayList<>();
		private Boolean unique;
		private String filterCondition;

		public Builder(Identifier indexIdentifier) {
			this.indexIdentifier = indexIdentifier;
		}

		public Builder unique(Boolean unique) {
			this.unique = unique;
			return this;
		}

		public Builder filterCondition(String filterCondition) {
			this.filterCondition = filterCondition;
			return this;
		}

		public Builder addColumn(ColumnInformation columnInformation) {
			columnList.add( columnInformation );
			return this;
		}

		public IndexInformationImpl build() {
			if ( columnList.isEmpty() ) {
				throw new SchemaManagementException(
						"Attempt to resolve JDBC metadata failed to find columns for index [" + indexIdentifier.getText() + "]"
				);
			}
			return new IndexInformationImpl( indexIdentifier, Collections.unmodifiableList( columnList ), unique, filterCondition );
		}
	}
}
