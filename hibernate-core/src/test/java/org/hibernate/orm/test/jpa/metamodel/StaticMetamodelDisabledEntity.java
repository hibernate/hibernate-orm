package org.hibernate.orm.test.jpa.metamodel;

import jakarta.persistence.ColumnResult;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.SqlResultSetMapping;

@Entity(name = "StaticMetamodelDisabledEntity")
@NamedQuery(name = "findAllDisabledEntities",
		query = "from StaticMetamodelDisabledEntity")
@NamedEntityGraph(name = "simpleDisabledEntityGraph")
@SqlResultSetMapping(name = "disabledEntityMapping",
		columns = @ColumnResult(name = "name"))
public class StaticMetamodelDisabledEntity {

	@Id
	private Long id;

	private String name;

	public Long getId() {
		return id;
	}

	public void setId(Long id) {
		this.id = id;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}
}
