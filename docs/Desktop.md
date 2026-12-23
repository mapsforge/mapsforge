### Desktop

To run the desktop samples can use the Gradle `run` task.

You can change the main class in `build.gradle` to run each sample and pass args:
```
./gradlew :mapsforge-samples-awt:run -Pargs=/path/to/theme,/path/to/hgt,/path/to/map1,/path/to/map2
```

To create a standalone executable jar, change the main class in `build.gradle` and run:
```
./gradlew :mapsforge-samples-awt:fatJar
```
The jar file can be found in `build/libs` folder. Depending on the main class, pass args on execution via command line:
```
java -jar mapsforge-samples-awt-master-SNAPSHOT-jar-with-dependencies.jar /path/to/theme /path/to/hgt /path/to/map1 /path/to/map2
```
The theme file and SRTM hgt folder are optional arguments.
