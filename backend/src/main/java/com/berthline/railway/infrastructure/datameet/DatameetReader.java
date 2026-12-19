package com.berthline.railway.infrastructure.datameet;

import com.berthline.railway.infrastructure.datameet.DatameetDataset.StationCollection;
import com.berthline.railway.infrastructure.datameet.DatameetDataset.TrainCollection;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.MappingIterator;
import tools.jackson.databind.json.JsonMapper;

/** Reads the dataset files from a local folder and fingerprints them with SHA-256. */
@Component
public class DatameetReader {

    public static final List<String> FILES = List.of("stations.json", "trains.json", "schedules.json");

    /** SHA-256 of the files at commit e0c538a1 (August 2016), the version this importer was written and checked for. */
    public static final Map<String, String> PINNED = Map.of(
            "stations.json", "9bd5e1da3a859e5359a95f40b6009aa468efb177da4faac57ffdcd7daeb4df18",
            "trains.json", "e434d9c56016ccdf2291ccd446586ef87a7fab101084efa5f68871ab27800167",
            "schedules.json", "105d63816acb177eac30a7d156eb2d312625a42ddebd273edee810d2989878ec");

    public boolean filesPresent(Path folder) {
        return FILES.stream().allMatch(file -> Files.isRegularFile(folder.resolve(file)));
    }

    private final JsonMapper json;

    DatameetReader(JsonMapper json) {
        this.json = json;
    }

    public Map<String, String> checksums(Path folder) {
        Map<String, String> sums = new LinkedHashMap<>();
        for (String file : FILES) {
            sums.put(file, sha256(folder.resolve(file)));
        }
        return sums;
    }

    public DatameetDataset read(Path folder) {
        Map<String, String> sums = checksums(folder);

        List<DatameetDataset.Station> stations = new ArrayList<>();
        StationCollection stationFile = json.readValue(folder.resolve("stations.json").toFile(), StationCollection.class);
        for (var feature : stationFile.features()) {
            var p = feature.properties();
            if (p == null) {
                continue;
            }
            Double lng = null;
            Double lat = null;
            var geometry = feature.geometry();
            if (geometry != null && geometry.coordinates() != null && geometry.coordinates().size() == 2) {
                lng = geometry.coordinates().get(0);
                lat = geometry.coordinates().get(1);
            }
            stations.add(new DatameetDataset.Station(p.code(), p.name(), p.state(), lat, lng));
        }

        List<DatameetDataset.Train> trains = new ArrayList<>();
        TrainCollection trainFile = json.readValue(folder.resolve("trains.json").toFile(), TrainCollection.class);
        for (var feature : trainFile.features()) {
            var p = feature.properties();
            if (p != null) {
                trains.add(new DatameetDataset.Train(p.number(), p.name(), p.type(), p.distance()));
            }
        }

        // schedules.json is large (about 80 MB): stream it row by row instead of building a tree.
        List<DatameetDataset.Stop> stops = new ArrayList<>();
        try (MappingIterator<DatameetDataset.Stop> rows = json.readerFor(DatameetDataset.Stop.class)
                .readValues(folder.resolve("schedules.json").toFile())) {
            rows.forEachRemaining(stops::add);
        }
        return new DatameetDataset(stations, trains, stops, sums);
    }

    private static String sha256(Path file) {
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(((DigestInputStream) in).getMessageDigest().digest());
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot read " + file.getFileName(), ex);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

}
