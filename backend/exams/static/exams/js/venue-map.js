(function () {
  "use strict";

  function initVenueMap() {
    var mapElement = document.getElementById("venue-map");
    var latitudeInput = document.getElementById("id_latitude");
    var longitudeInput = document.getElementById("id_longitude");
    var radiusInput = document.getElementById("id_radius_m");

    if (
      !mapElement ||
      !latitudeInput ||
      !longitudeInput ||
      !radiusInput ||
      typeof window.L === "undefined"
    ) {
      return;
    }

    var fallbackCentre = [-13.2543, 34.3015];
    var fallbackRadius = 150;

    function readCentre() {
      var latitude = Number.parseFloat(latitudeInput.value);
      var longitude = Number.parseFloat(longitudeInput.value);
      if (
        !Number.isFinite(latitude) ||
        !Number.isFinite(longitude) ||
        latitude < -90 ||
        latitude > 90 ||
        longitude < -180 ||
        longitude > 180
      ) {
        return null;
      }
      return [latitude, longitude];
    }

    function readRadius() {
      var radius = Number.parseFloat(radiusInput.value);
      if (!Number.isFinite(radius) || radius < 1) {
        return fallbackRadius;
      }
      return radius;
    }

    var initialCentre = readCentre();
    var map = window.L.map(mapElement, { scrollWheelZoom: false }).setView(
      initialCentre || fallbackCentre,
      initialCentre ? 16 : 6
    );

    window.L.tileLayer(
      "https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png",
      {
        maxZoom: 19,
        attribution:
          '&copy; <a href="https://www.openstreetmap.org/copyright">' +
          "OpenStreetMap</a> contributors",
      }
    ).addTo(map);

    var marker = null;
    var circle = null;

    function writeCentre(latlng) {
      latitudeInput.value = latlng.lat.toFixed(6);
      longitudeInput.value = latlng.lng.toFixed(6);
    }

    function draw(latlng, radius) {
      if (marker === null) {
        marker = window.L.marker(latlng, { draggable: true }).addTo(map);
        marker.on("dragend", function () {
          var position = marker.getLatLng();
          writeCentre(position);
          draw(position, readRadius());
        });
      } else {
        marker.setLatLng(latlng);
      }

      if (circle === null) {
        circle = window.L.circle(latlng, {
          radius: radius,
          color: "#0a66c2",
          fillColor: "#0a66c2",
          fillOpacity: 0.15,
        }).addTo(map);
      } else {
        circle.setLatLng(latlng);
        circle.setRadius(radius);
      }
    }

    if (initialCentre) {
      draw(initialCentre, readRadius());
      map.fitBounds(circle.getBounds().pad(0.3));
    }

    map.on("click", function (event) {
      writeCentre(event.latlng);
      draw(event.latlng, readRadius());
    });

    latitudeInput.addEventListener("change", function () {
      var centre = readCentre();
      if (centre) {
        draw(window.L.latLng(centre[0], centre[1]), readRadius());
      }
    });

    longitudeInput.addEventListener("change", function () {
      var centre = readCentre();
      if (centre) {
        draw(window.L.latLng(centre[0], centre[1]), readRadius());
      }
    });

    radiusInput.addEventListener("input", function () {
      var centre = readCentre();
      if (centre) {
        draw(window.L.latLng(centre[0], centre[1]), readRadius());
      }
    });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initVenueMap);
  } else {
    initVenueMap();
  }
})();
