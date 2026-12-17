package org.hibernate.persister.collection.mutation;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.spi.mutation.TableMapping;

/**
 * @author Steve Ebersole
 */
public class CollectionTableMapping implements TableMapping {
	private final String tableName;
	private final String[] spaces;
	private final boolean isJoinTable;
	private final boolean isInverse;
	private final MutationDetails insertDetails;
	private final MutationDetails updateDetails;
	private final boolean cascadeDeleteEnabled;
	private final MutationDetails deleteAllDetails;
	private final MutationDetails deleteRowDetails;

//	ForeignKeyDescriptor collectionKey;
//	private final ForeignKeyDescriptor elementFk;
//	private final ForeignKeyDescriptor indexFk;

	public CollectionTableMapping(
			@Nonnull String tableName,
			@Nonnull String[] spaces,
			boolean isJoinTable,
			boolean isInverse,
			@Nonnull MutationDetails insertDetails,
			@Nonnull MutationDetails updateDetails,
			boolean cascadeDeleteEnabled,
			@Nonnull MutationDetails deleteAllDetails,
			@Nonnull MutationDetails deleteRowDetails) {
		this.tableName = tableName;
		this.spaces = spaces;
		this.isJoinTable = isJoinTable;
		this.isInverse = isInverse;
		this.insertDetails = insertDetails;
		this.updateDetails = updateDetails;
		this.cascadeDeleteEnabled = cascadeDeleteEnabled;
		this.deleteAllDetails = deleteAllDetails;
		this.deleteRowDetails = deleteRowDetails;
	}

	/**
	 * Creates an auxiliary table mapping (for history or audit tables)
	 * based on an existing collection table mapping.
	 */
	public CollectionTableMapping(@Nonnull CollectionTableMapping baseMapping, @Nonnull String tableName) {
		this.tableName = tableName;
		this.spaces = appendSpace( baseMapping.spaces, tableName );
		this.isJoinTable = baseMapping.isJoinTable;
		this.isInverse = baseMapping.isInverse;
		this.insertDetails = baseMapping.insertDetails;
		this.updateDetails = baseMapping.updateDetails;
		this.cascadeDeleteEnabled = baseMapping.cascadeDeleteEnabled;
		this.deleteAllDetails = baseMapping.deleteAllDetails;
		this.deleteRowDetails = baseMapping.deleteRowDetails;
	}

	/// A mapping of an auxiliary table of the given collection table, none of
	/// whose operations expects a particular row count, since the row it reads
	/// or writes may legitimately be absent.
	@Nonnull
	public static CollectionTableMapping auxiliary(@Nonnull CollectionTableMapping baseMapping, @Nonnull String tableName) {
		return new CollectionTableMapping(
				tableName,
				appendSpace( baseMapping.spaces, tableName ),
				baseMapping.isJoinTable,
				baseMapping.isInverse,
				new MutationDetails( MutationType.INSERT, Expectation.None.INSTANCE, null, false ),
				new MutationDetails( MutationType.UPDATE, Expectation.None.INSTANCE, null, false ),
				baseMapping.cascadeDeleteEnabled,
				new MutationDetails( MutationType.DELETE, Expectation.None.INSTANCE, null, false ),
				new MutationDetails( MutationType.DELETE, Expectation.None.INSTANCE, null, false )
		);
	}

	@Nonnull
	private static String[] appendSpace(@Nonnull String[] baseSpaces, @Nonnull String newSpace) {
		for ( String space : baseSpaces ) {
			if ( newSpace.equals( space ) ) {
				return baseSpaces;
			}
		}
		final var spaces = new String[baseSpaces.length + 1];
		System.arraycopy( baseSpaces, 0, spaces, 0, baseSpaces.length );
		spaces[baseSpaces.length] = newSpace;
		return spaces;
	}

	@Nonnull
	@Override
	public String getTableName() {
		return tableName;
	}

	@Nonnull
	public String[] getSpaces() {
		return spaces;
	}

	@Override
	public boolean containsTableName(@Nonnull String tableName) {
		if ( this.tableName.equals( tableName ) ) {
			return true;
		}
		for ( String space : spaces ) {
			if ( space.equals( tableName ) ) {
				return true;
			}
		}

		return false;
	}

	@Nullable
	@Override
	@org.hibernate.SPI(org.hibernate.SPI.Role.USE)
	public KeyDetails getKeyDetails() {
		// todo (tuple-cleanup) : implement this
		return null;
	}

	public boolean isJoinTable() {
		return isJoinTable;
	}

	@Override
	public int relativePosition() {
		return 0;
	}

	@Override
	public boolean isOptional() {
		return false;
	}

	@Override
	public boolean isInverse() {
		return isInverse;
	}

	@Override
	public boolean isIdentifierTable() {
		// if there is an id (id-bag), the collection table would hold it
		return true;
	}

	@Nonnull
	@Override
	public MutationDetails getInsertDetails() {
		return insertDetails;
	}

	@Nonnull
	@Override
	public MutationDetails getUpdateDetails() {
		return updateDetails;
	}

	@Override
	public boolean isCascadeDeleteEnabled() {
		return cascadeDeleteEnabled;
	}

	@Nonnull
	@Override
	public MutationDetails getDeleteDetails() {
		return deleteAllDetails;
	}

	@Nonnull
	public MutationDetails getDeleteRowDetails() {
		return deleteRowDetails;
	}
}
