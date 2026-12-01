package com.lifemetrics.backend.ddareungi;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DdareungiStationRepository extends JpaRepository<DdareungiStation, String> {

    List<DdareungiStation> findByStationNo(String stationNo);

    List<DdareungiStation> findByStationName(String stationName);

    List<DdareungiStation> findByStationNameContaining(String keyword);

    /** 좌표 주변(위도 ±dLat, 경도 ±dLon 사각형) 대여소. 가장 가까운 곳은 호출 쪽에서 거리로 고른다. */
    @Query(value = "SELECT * FROM ddareungi_station WHERE lat BETWEEN :lat - :dLat AND :lat + :dLat "
            + "AND lon BETWEEN :lon - :dLon AND :lon + :dLon", nativeQuery = true)
    List<DdareungiStation> findInBox(@Param("lat") double lat, @Param("lon") double lon,
                                     @Param("dLat") double dLat, @Param("dLon") double dLon);
}
