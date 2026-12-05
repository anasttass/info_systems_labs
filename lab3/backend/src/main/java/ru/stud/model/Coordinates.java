package ru.stud.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.DecimalMax;
import lombok.Setter;
import lombok.Getter;
import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;


@Getter
@Setter
@Entity
@Cacheable
@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "coordinates")
@Table(name = "lab2_coordinates")
public class Coordinates {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Double x;

    @Column(nullable = false)
    @DecimalMax(value = "781")
    private Float y;

}
