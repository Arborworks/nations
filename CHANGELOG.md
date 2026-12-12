# Changelog

## Unreleased

- M1: `/nations create | invite | join | leave | kick | promote | demote | transfer | disband | info | list`.
  Roles owner, officer, member; permission checks; names 3 to 20 letters, digits, `_`, `-`, unique ignoring case.
  Data in `arbor-data/nations/`, one record per nation keyed by its uuid, written with `DataStore.setAll`.
