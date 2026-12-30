# PIN areas

India Post's delivery areas: "All India Pincode Boundary Geo JSON" of the Department of Posts, data.gov.in, 2025, under the Government Open Data License - India.
Made smaller for phones: lines simplified to about 9 m, cut into squares of half a degree (`<floor(lat/0.5)>_<floor(lon/0.5)>.json`).

A file is `[[PIN, [ring, ...]], ...]`; a ring is `[dy, dx, dy, dx, ...]`, steps in 0.00001 degrees from the square's south-west corner. A point is inside when it is inside an odd number of rings.
