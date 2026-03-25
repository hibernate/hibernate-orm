package org.hibernate.orm.test.annotations.namingstrategy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

@Entity(name = "AuditedSecondaryChild")
@Table
@SecondaryTable(name = "child_details")
public class AuditedSecondaryChild extends AuditedJoinedParent {
	@Column(table = "child_details")
	private String detail;
}
